package com.peersplit.app.ui.screens

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.animation.core.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.peersplit.app.crypto.KeyManager
import com.peersplit.app.crypto.QrCodeUtil
import com.peersplit.app.data.model.ExpenseCategory
import com.peersplit.app.data.model.ExpenseItem
import com.peersplit.app.data.model.Member
import com.peersplit.app.data.repository.GroupDetail
import com.peersplit.app.ui.theme.BalanceNegative
import com.peersplit.app.ui.theme.BalancePositive
import com.peersplit.app.ui.theme.BlockchainAccent
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import com.peersplit.app.util.CurrencyUtil
import com.peersplit.app.util.ExportUtil
import com.peersplit.app.util.NameUtil
import com.peersplit.app.util.ShareUtil
import com.peersplit.app.util.UpiUtil
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupDetailScreen(
    groupDetail: GroupDetail?,
    isLoading: Boolean = true,
    loadError: String? = null,
    onRetryLoad: () -> Unit = {},
    inviteCode: String?,
    actionError: String? = null,
    onRetryAction: () -> Unit = {},
    onBackClick: () -> Unit,
    onAddExpenseClick: () -> Unit,
    onEditExpenseClick: (expenseId: String) -> Unit = {},
    onSettleUpClick: (payer: String?, payee: String?, amount: Double?) -> Unit = { _, _, _ -> },
    onAuditLedgerClick: () -> Unit,
    onGenerateInvite: () -> Unit,
    onDismissInvite: () -> Unit,
    onAddOfflineMember: (displayName: String, upiId: String?, phone: String?) -> Unit = { _, _, _ -> },
    onVoidExpense: (expenseId: String, description: String) -> Unit = { _, _ -> },
    onUpdateBudget: (budget: Double) -> Unit = {},
    onArchiveGroup: (isArchived: Boolean) -> Unit = {},
    onDeleteGroup: () -> Unit = {},
    onUpdateMemberContact: (pubkey: String, phone: String?, upiId: String?) -> Unit = { _, _, _ -> },
    isSyncing: Boolean = false,
    onManualSync: (onDone: () -> Unit) -> Unit = {},
    importProgress: com.peersplit.app.util.ImportProgress = com.peersplit.app.util.ImportProgress(),
    onDismissImportResult: () -> Unit = {},
    onRetryImport: () -> Unit = {},
    onImportExpenses: (List<com.peersplit.app.util.ParsedImportExpense>) -> Unit = {}
) {
    val context = LocalContext.current
    val pagerState = rememberPagerState(pageCount = { 3 })
    var showExportMenu by remember { mutableStateOf(false) }

    // Add Offline Member Dialog state
    var showAddMemberDialog by rememberSaveable { mutableStateOf(false) }
    var newMemberName by rememberSaveable { mutableStateOf("") }
    var newMemberPhone by rememberSaveable { mutableStateOf("") }
    var newMemberUpi by rememberSaveable { mutableStateOf("") }

    // Edit Member Contact / UPI Dialog state
    var memberForUpiEditKey by rememberSaveable { mutableStateOf<String?>(null) }
    val memberForUpiEdit = groupDetail?.members?.firstOrNull { it.pubkey == memberForUpiEditKey }
    var editPhoneInput by rememberSaveable { mutableStateOf("") }
    var editUpiInput by rememberSaveable { mutableStateOf("") }

    // Contact Picker Launcher (used by both Add Member and Edit Member dialogs)
    var contactPickTarget by rememberSaveable { mutableStateOf("ADD") } // "ADD" or "EDIT"
    val contactPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val picked = UpiUtil.readContactFromPickerUri(context, result.data?.data)
            if (picked != null) {
                if (contactPickTarget == "ADD") {
                    if (picked.name.isNotBlank()) newMemberName = picked.name
                    if (picked.phone.isNotBlank()) newMemberPhone = picked.phone
                } else {
                    if (picked.phone.isNotBlank()) editPhoneInput = picked.phone
                }
            }
        }
    }

    // Budget Target Dialog state
    var showBudgetDialog by remember { mutableStateOf(false) }
    var budgetInputText by rememberSaveable { mutableStateOf("") }

    // Expense Detail Bottom Sheet state
    var selectedExpenseForDetail by remember { mutableStateOf<ExpenseItem?>(null) }
    var showVoidConfirmDialog by remember { mutableStateOf<ExpenseItem?>(null) }

    // Delete Group Confirmation Dialog state
    var showDeleteGroupDialog by remember { mutableStateOf(false) }

    // Import CSV / XLSX State & File Picker Launcher
    var showImportConfirmDialog by remember { mutableStateOf<com.peersplit.app.util.ImportAnalysisResult?>(null) }
    val isImportingInProgress = importProgress.running
    var importProgressText by remember { mutableStateOf("") }
    val coroutineScope = rememberCoroutineScope()

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null && groupDetail != null) {
            coroutineScope.launch {
                val analysis = withContext(Dispatchers.IO) { com.peersplit.app.util.ImportUtil.analyzeFile(context, uri, groupDetail) }
                showImportConfirmDialog = analysis
            }
        }
    }

    if (groupDetail == null) {
        GroupUnavailableScreen("Group", isLoading, loadError, onBackClick, onRetryLoad)
        return
    }

    val activeExpensesCount = remember(groupDetail.expenses) {
        groupDetail.expenses.count { !it.isVoided }
    }

    Scaffold(
        bottomBar = {
            if (actionError != null) Surface(tonalElevation = 3.dp) {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(actionError, Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = onRetryAction) { Text("Retry") }
                }
            }
        },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(groupDetail.group.name, fontWeight = FontWeight.Bold)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = if (groupDetail.isLedgerIntact) BalancePositive else BalanceNegative,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                if (groupDetail.isLedgerIntact) "Local ledger available" else "Ledger awaiting verification",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (groupDetail.isLedgerIntact) BalancePositive else BalanceNegative
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    val groupSyncRotation by animateFloatAsState(
                        targetValue = if (isSyncing) 360f else 0f,
                        animationSpec = if (isSyncing) infiniteRepeatable(tween(750, easing = LinearEasing)) else tween(300),
                        label = "groupSyncRotation"
                    )
                    IconButton(
                        onClick = {
                            if (!isSyncing) {
                                onManualSync {
                                    Toast.makeText(context, "Sync requested", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    ) {
                        Icon(
                            Icons.Default.Sync,
                            contentDescription = "Sync Group Now",
                            modifier = Modifier.graphicsLayer { rotationZ = groupSyncRotation },
                            tint = if (isSyncing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        )
                    }
                    IconButton(onClick = { showAddMemberDialog = true }) {
                        Icon(Icons.Default.PersonAdd, contentDescription = "Add Member")
                    }
                    IconButton(onClick = onGenerateInvite) {
                        Icon(Icons.Default.Share, contentDescription = "Invite Members")
                    }
                    Box {
                        IconButton(onClick = { showExportMenu = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "More Options")
                        }
                        DropdownMenu(
                            expanded = showExportMenu,
                            onDismissRequest = { showExportMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Add Member") },
                                onClick = {
                                    showExportMenu = false
                                    showAddMemberDialog = true
                                },
                                leadingIcon = { Icon(Icons.Default.PersonAdd, contentDescription = null) }
                            )
                            DropdownMenuItem(
                                text = { Text("Set Group / Monthly Budget") },
                                onClick = {
                                    showExportMenu = false
                                    budgetInputText = if (groupDetail.group.monthlyBudget > 0) {
                                        String.format(Locale.US, "%.0f", groupDetail.group.monthlyBudget)
                                    } else ""
                                    showBudgetDialog = true
                                },
                                leadingIcon = { Icon(Icons.Default.AccountBalanceWallet, contentDescription = null) }
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("Import CSV / Excel (.xlsx)") },
                                onClick = {
                                    showExportMenu = false
                                    filePickerLauncher.launch(
                                        arrayOf(
                                            "text/comma-separated-values",
                                            "text/csv",
                                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                            "application/vnd.ms-excel",
                                            "application/octet-stream",
                                            "*/*"
                                        )
                                    )
                                },
                                leadingIcon = { Icon(Icons.Default.FileOpen, contentDescription = null) }
                            )
                            DropdownMenuItem(
                                text = { Text("Share Formatted Statement") },
                                onClick = {
                                    showExportMenu = false
                                    ExportUtil.shareStatement(context, groupDetail, asCsv = false)
                                },
                                leadingIcon = { Icon(Icons.Default.Description, contentDescription = null) }
                            )
                            DropdownMenuItem(
                                text = { Text("Export CSV Spreadsheet") },
                                onClick = {
                                    showExportMenu = false
                                    ExportUtil.shareStatement(context, groupDetail, asCsv = true)
                                },
                                leadingIcon = { Icon(Icons.Default.TableChart, contentDescription = null) }
                            )
                            DropdownMenuItem(
                                text = { Text("Verify Security & History") },
                                onClick = {
                                    showExportMenu = false
                                    onAuditLedgerClick()
                                },
                                leadingIcon = { Icon(Icons.Default.Shield, contentDescription = null) }
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text(if (groupDetail.group.isArchived) "Unarchive Group" else "Archive Group") },
                                onClick = {
                                    showExportMenu = false
                                    onArchiveGroup(!groupDetail.group.isArchived)
                                },
                                leadingIcon = { Icon(Icons.Default.Archive, contentDescription = null) }
                            )
                            DropdownMenuItem(
                                text = { Text("Delete Group", color = MaterialTheme.colorScheme.error) },
                                onClick = {
                                    showExportMenu = false
                                    showDeleteGroupDialog = true
                                },
                                leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) }
                            )
                        }
                    }
                }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onAddExpenseClick,
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text("Add Expense") }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            TabRow(selectedTabIndex = pagerState.currentPage) {
                Tab(
                    selected = pagerState.currentPage == 0,
                    onClick = { coroutineScope.launch { pagerState.animateScrollToPage(0) } },
                    text = { Text(if (groupDetail.group.isPersonalSolo) "Overview" else "Debts") }
                )
                Tab(
                    selected = pagerState.currentPage == 1,
                    onClick = { coroutineScope.launch { pagerState.animateScrollToPage(1) } },
                    text = { Text("Expenses ($activeExpensesCount)") }
                )
                Tab(
                    selected = pagerState.currentPage == 2,
                    onClick = { coroutineScope.launch { pagerState.animateScrollToPage(2) } },
                    text = { Text("Analytics 📊") }
                )
            }

            val launchImportPicker = {
                filePickerLauncher.launch(
                    arrayOf(
                        "text/comma-separated-values",
                        "text/csv",
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                        "application/vnd.ms-excel",
                        "application/octet-stream",
                        "*/*"
                    )
                )
            }

            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                beyondViewportPageCount = 1
            ) { page ->
                when (page) {
                    0 -> BalancesAndDebtsTab(
                        groupDetail = groupDetail,
                        onSettleUpClick = onSettleUpClick,
                        onAddMemberClick = { showAddMemberDialog = true },
                        onShareInviteClick = onGenerateInvite,
                        onEditMemberUpi = { member ->
                            editPhoneInput = member.phone ?: ""
                            editUpiInput = member.upiId ?: ""
                            memberForUpiEditKey = member.pubkey
                        },
                        onSetBudgetClick = {
                            budgetInputText = if (groupDetail.group.monthlyBudget > 0) {
                                String.format(Locale.US, "%.0f", groupDetail.group.monthlyBudget)
                            } else ""
                            showBudgetDialog = true
                        },
                        onAddExpenseClick = onAddExpenseClick,
                        onImportClick = launchImportPicker,
                        onViewAllExpensesClick = { coroutineScope.launch { pagerState.animateScrollToPage(1) } },
                        onExpenseClick = { selectedExpenseForDetail = it },
                        onAuditLedgerClick = onAuditLedgerClick
                    )
                    1 -> ExpensesTab(
                        groupDetail = groupDetail,
                        onExpenseClick = { selectedExpenseForDetail = it },
                        onAddExpenseClick = onAddExpenseClick,
                        onImportClick = launchImportPicker
                    )
                    2 -> AnalyticsTab(
                        groupDetail = groupDetail,
                        onSetBudgetClick = {
                            budgetInputText = if (groupDetail.group.monthlyBudget > 0) {
                                String.format(Locale.US, "%.0f", groupDetail.group.monthlyBudget)
                            } else ""
                            showBudgetDialog = true
                        }
                    )
                }
            }
        }
    }

    // Edit Member Phone & UPI Dialog
    if (memberForUpiEdit != null) {
        val m = memberForUpiEdit!!
        AlertDialog(
            onDismissRequest = { memberForUpiEditKey = null },
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Contact & UPI: ${m.displayName}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    AssistChip(
                        onClick = {
                            contactPickTarget = "EDIT"
                            try {
                                contactPickerLauncher.launch(UpiUtil.createPickContactPhoneIntent())
                            } catch (e: Exception) {
                                Toast.makeText(context, "Contacts app unavailable", Toast.LENGTH_SHORT).show()
                            }
                        },
                        label = { Text("Contacts", style = MaterialTheme.typography.labelSmall) },
                        leadingIcon = { Icon(Icons.Default.ContactPhone, contentDescription = null, modifier = Modifier.size(15.dp)) }
                    )
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Add ${if (m.isCurrentUser) "your" else "${m.displayName}'s"} phone number or UPI ID for automatic member linking, WhatsApp reminders, and GPay/PhonePe settlements.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = editPhoneInput,
                        onValueChange = { editPhoneInput = it },
                        label = { Text("Phone Number (Optional)") },
                        placeholder = { Text("Include country code, e.g. +971 50 123 4567") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp)
                    )
                    OutlinedTextField(
                        value = editUpiInput,
                        onValueChange = { editUpiInput = it },
                        label = { Text("UPI ID (Optional)") },
                        placeholder = { Text("e.g. name@okhdfcbank, 9876543210@ybl") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp)
                    )
                    val normEditPhone = com.peersplit.app.util.PhoneNumbers.indianMobile(editPhoneInput)
                    if (normEditPhone != null) {
                        Text(
                            "Quick-fill UPI ID from phone:",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf("@ybl", "@okaxis", "@paytm", "@upi").forEach { suffix ->
                                SuggestionChip(
                                    onClick = { editUpiInput = "$normEditPhone$suffix" },
                                    label = { Text(suffix, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cleanPhone = KeyManager.normalizePhone(editPhoneInput).takeIf { it.isNotBlank() }
                        val cleanUpi = editUpiInput.trim().takeIf { it.isNotBlank() }
                        onUpdateMemberContact(m.pubkey, cleanPhone, cleanUpi)
                        if (m.isCurrentUser) {
                            KeyManager.updatePhone(context, cleanPhone ?: "")
                            KeyManager.updateUpiId(context, cleanUpi ?: "")
                        }
                        Toast.makeText(context, "Contact & UPI updated for ${m.displayName}!", Toast.LENGTH_SHORT).show()
                        memberForUpiEditKey = null
                    }
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { memberForUpiEditKey = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Add Offline / Ghost Member Dialog
    if (showAddMemberDialog) {
        AlertDialog(
            onDismissRequest = { showAddMemberDialog = false },
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Add Group Member", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    AssistChip(
                        onClick = {
                            contactPickTarget = "ADD"
                            try {
                                contactPickerLauncher.launch(UpiUtil.createPickContactPhoneIntent())
                            } catch (e: Exception) {
                                Toast.makeText(context, "Contacts app unavailable", Toast.LENGTH_SHORT).show()
                            }
                        },
                        label = { Text("Contacts", style = MaterialTheme.typography.labelSmall) },
                        leadingIcon = { Icon(Icons.Default.ContactPhone, contentDescription = null, modifier = Modifier.size(15.dp)) }
                    )
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Pick a friend from Contacts or type their name & optional phone number so they automatically link when they join.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = newMemberName,
                        onValueChange = { newMemberName = it },
                        label = { Text("Member Name") },
                        placeholder = { Text("e.g. Rahul, Priya") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = newMemberPhone,
                        onValueChange = { newMemberPhone = it },
                        label = { Text("Phone Number (Optional)") },
                        placeholder = { Text("Include country code, e.g. +971 50 123 4567") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = newMemberUpi,
                        onValueChange = { newMemberUpi = it },
                        label = { Text("UPI ID (Optional)") },
                        placeholder = { Text("e.g. rahul@upi") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    val normNewPhone = com.peersplit.app.util.PhoneNumbers.indianMobile(newMemberPhone)
                    if (normNewPhone != null) {
                        Text(
                            "Quick-fill UPI ID from phone:",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf("@ybl", "@okaxis", "@paytm", "@upi").forEach { suffix ->
                                SuggestionChip(
                                    onClick = { newMemberUpi = "$normNewPhone$suffix" },
                                    label = { Text(suffix, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = newMemberName.isNotBlank(),
                    onClick = {
                        val cleanPhone = KeyManager.normalizePhone(newMemberPhone).takeIf { it.isNotBlank() }
                        val cleanUpi = newMemberUpi.trim().takeIf { it.isNotBlank() }
                        onAddOfflineMember(newMemberName.trim(), cleanUpi, cleanPhone)
                        Toast.makeText(context, "${newMemberName.trim()} added to group!", Toast.LENGTH_SHORT).show()
                        newMemberName = ""
                        newMemberPhone = ""
                        newMemberUpi = ""
                        showAddMemberDialog = false
                    }
                ) {
                    Text("Add Member")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddMemberDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Set Budget Target Dialog
    if (showBudgetDialog) {
        val sym = CurrencyUtil.getSymbol(groupDetail.group.currency)
        AlertDialog(
            onDismissRequest = { showBudgetDialog = false },
            title = { Text("Set Spending Budget") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        "Set a target budget for ${groupDetail.group.name} to track spending progress (enter 0 to remove budget).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = budgetInputText,
                        onValueChange = { budgetInputText = it },
                        label = { Text("Budget Limit (${groupDetail.group.currency})") },
                        prefix = { Text("$sym ") },
                        placeholder = { Text("e.g. 25000") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val b = budgetInputText.toDoubleOrNull() ?: 0.0
                        onUpdateBudget(b)
                        Toast.makeText(
                            context,
                            if (b > 0) "Budget updated to ${CurrencyUtil.formatAmount(b, groupDetail.group.currency)}" else "Budget cleared",
                            Toast.LENGTH_SHORT
                        ).show()
                        showBudgetDialog = false
                    }
                ) {
                    Text("Save Budget")
                }
            },
            dismissButton = {
                TextButton(onClick = { showBudgetDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Expense Detail & Void Bottom Sheet / Dialog
    if (selectedExpenseForDetail != null) {
        val exp = selectedExpenseForDetail!!
        val memberMap = groupDetail.members.associate { it.pubkey to it.displayName }
        val dateFormat = remember { SimpleDateFormat("MMM dd, yyyy • hh:mm a", Locale.getDefault()) }
        val category = ExpenseCategory.fromName(exp.category)

        ModalBottomSheet(
            onDismissRequest = { selectedExpenseForDetail = null }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(category.composeColor().copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(category.iconEmoji, fontSize = 22.sp)
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = exp.description,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                textDecoration = if (exp.isVoided) TextDecoration.LineThrough else TextDecoration.None
                            )
                            Text(
                                text = "${category.displayName} • ${exp.splitType} Split",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Text(
                        text = CurrencyUtil.formatAmount(exp.totalAmount, exp.currency),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = if (exp.isVoided) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    )
                }

                if (exp.isVoided) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            "⚠️ This expense was cancelled and is excluded from balances.",
                            modifier = Modifier.padding(10.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                if (exp.note.isNotBlank()) {
                    Text(
                        "Note: “${com.peersplit.app.util.ImportNotes.display(exp.note)}”",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                HorizontalDivider()

                // Paid By Breakdown
                Text("PAID BY", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (exp.payers.size > 1) {
                    exp.payers.forEach { p ->
                        val pName = memberMap[p.userPubkey] ?: "Member (${p.userPubkey.take(6)})"
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(pName, style = MaterialTheme.typography.bodyMedium)
                            Text(CurrencyUtil.formatAmount(p.amount, exp.currency), fontWeight = FontWeight.SemiBold, color = BalancePositive)
                        }
                    }
                } else {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(exp.payerName, style = MaterialTheme.typography.bodyMedium)
                        Text(CurrencyUtil.formatAmount(exp.totalAmount, exp.currency), fontWeight = FontWeight.SemiBold, color = BalancePositive)
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                // Split Breakdown
                Text("ITEMIZED SPLIT BREAKDOWN", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                exp.splits.forEach { split ->
                    val sName = memberMap[split.userPubkey] ?: "Member (${split.userPubkey.take(6)})"
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(sName, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            CurrencyUtil.formatAmount(split.amount, exp.currency),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                HorizontalDivider()

                // Audit verification badge
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = BalancePositive, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Verified • ${dateFormat.format(Date(exp.timestamp))}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                // Edit & Void / Delete Expense Actions
                if (!exp.isVoided) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (exp.splitType != "SETTLEMENT") {
                            Button(
                                onClick = {
                                    val targetId = exp.id
                                    selectedExpenseForDetail = null
                                    onEditExpenseClick(targetId)
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Edit Expense")
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                showVoidConfirmDialog = exp
                            },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Default.DeleteForever, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Remove")
                        }
                    }
                }
            }
        }
    }

    // Invite Code Dialog
    if (inviteCode != null) {
        val inviteQrState = remember(inviteCode) { mutableStateOf<android.graphics.Bitmap?>(null) }
        LaunchedEffect(inviteCode) {
            inviteQrState.value = withContext(Dispatchers.Default) {
                try { QrCodeUtil.generateQrBitmap(inviteCode) } catch (_: Exception) { null }
            }
        }
        val qrBitmap = inviteQrState.value

        AlertDialog(
            onDismissRequest = onDismissInvite,
            title = { Text("Group Invite Link") },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (qrBitmap != null) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color.White,
                            modifier = Modifier.padding(bottom = 8.dp)
                        ) {
                            Image(
                                bitmap = qrBitmap.asImageBitmap(),
                                contentDescription = "Scan to Join Group",
                                filterQuality = FilterQuality.None,
                                modifier = Modifier
                                    .size(220.dp)
                                    .padding(8.dp)
                            )
                        }
                        Text(
                            "Scan QR code or copy invite link",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                    }

                    Text(
                        "Share this link or QR code with friends so they can join this group securely.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = inviteCode,
                            modifier = Modifier.padding(10.dp),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            maxLines = 3
                        )
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            ShareUtil.copySensitive(context, "PeerSplit Invite", inviteCode)
                            Toast.makeText(context, "Invite link copied to clipboard!", Toast.LENGTH_SHORT).show()
                            onDismissInvite()
                        }
                    ) {
                        Text("Copy Link")
                    }
                    Button(
                        onClick = {
                            val shareText = "Join my expense sharing group *${groupDetail.group.name}* on PeerSplit!\n\n" +
                                    "Tap this link on your phone: $inviteCode\n\n" +
                                    "Or open PeerSplit and scan/pick the attached QR code."
                            ShareUtil.shareTextWithImage(
                                context = context,
                                text = shareText,
                                image = qrBitmap,
                                imageName = "peersplit_invite_qr",
                                chooserTitle = "Share Group Invite via",
                                subject = "PeerSplit Invite: ${groupDetail.group.name}"
                            )
                            onDismissInvite()
                        }
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Share")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissInvite) {
                    Text("Close")
                }
            }
        )
    }

    // Delete Group Confirmation Dialog
    if (showDeleteGroupDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteGroupDialog = false },
            title = { Text("Delete '${groupDetail.group.name}'?") },
            text = {
                Text(
                    "Are you sure you want to permanently delete this group? All expenses and balances for this group will be wiped from your device.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteGroupDialog = false
                        onDeleteGroup()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteGroupDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Void Expense Confirmation Dialog
    if (showVoidConfirmDialog != null) {
        val targetExp = showVoidConfirmDialog!!
        AlertDialog(
            onDismissRequest = { showVoidConfirmDialog = null },
            title = { Text("Remove '${targetExp.description}'?") },
            text = {
                Text(
                    "This expense will be reversed and excluded from all member balances.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onVoidExpense(targetExp.id, targetExp.description)

                        showVoidConfirmDialog = null
                        selectedExpenseForDetail = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Remove")
                }
            },
            dismissButton = {
                TextButton(onClick = { showVoidConfirmDialog = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (importProgress.running || importProgress.outcome != null) {
        AlertDialog(
            onDismissRequest = { if (!importProgress.running) onDismissImportResult() },
            title = { Text(if (importProgress.running) "Importing expenses" else "Import results") },
            text = {
                Column {
                    if (importProgress.running) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text("Processed ${importProgress.done} of ${importProgress.total}")
                    } else importProgress.outcome?.let { result ->
                        Text("${result.imported} imported, ${result.skipped} already imported, ${result.failures.size} failed")
                        LazyColumn(Modifier.heightIn(max = 240.dp)) {
                            items(result.failures) { failure -> Text("${failure.expense.description}: ${failure.reason}", Modifier.padding(vertical = 4.dp)) }
                        }
                    }
                }
            },
            confirmButton = {
                if (!importProgress.running) TextButton(onClick = onDismissImportResult) { Text("Done") }
            },
            dismissButton = {
                if (!importProgress.running && importProgress.outcome?.failures?.isNotEmpty() == true)
                    TextButton(onClick = onRetryImport) { Text("Retry failed rows") }
            }
        )
    }

    // Import CSV / Excel Confirmation Dialog
    if (showImportConfirmDialog != null) {
        val analysis = showImportConfirmDialog!!
        AlertDialog(
            onDismissRequest = { if (!isImportingInProgress) showImportConfirmDialog = null },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.FileOpen, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Import Expenses")
                }
            },
            text = {
                if (isImportingInProgress) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator()
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = if (importProgressText.isNotBlank()) importProgressText else "Importing and securing expenses...",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                } else if (analysis.errorMessage != null) {
                    Text(analysis.errorMessage, color = MaterialTheme.colorScheme.error)
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Found ${analysis.newExpenses.size} new expense(s) totaling ${CurrencyUtil.formatAmount(analysis.totalAmount, groupDetail.group.currency)}.",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        if (analysis.skippedDuplicates > 0) {
                            Text(
                                "ℹ️ ${analysis.skippedDuplicates} duplicate expense(s) already in the group will be skipped.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (analysis.detectedPayers.isNotEmpty()) {
                            Text(
                                "Detected Payers: ${analysis.detectedPayers.joinToString(", ")}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Text(
                            "Imported expenses will be signed, added to this group's ledger, and queued for synchronization when connected.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            },
            confirmButton = {
                if (!isImportingInProgress && analysis.errorMessage == null && analysis.newExpenses.isNotEmpty()) {
                    Button(
                        onClick = {
                            val rows = analysis.newExpenses
                            showImportConfirmDialog = null
                            onImportExpenses(rows)
                        }
                    ) {
                        Text("Import ${analysis.newExpenses.size} Expenses")
                    }
                }
            },
            dismissButton = {
                if (!isImportingInProgress) {
                    TextButton(onClick = { showImportConfirmDialog = null }) {
                        Text("Cancel")
                    }
                }
            }
        )
    }
}

@Composable
fun BudgetProgressCard(
    totalSpent: Double,
    budgetLimit: Double,
    currency: String,
    onEditBudgetClick: () -> Unit
) {
    val ratio = if (budgetLimit > 0) (totalSpent / budgetLimit).toFloat() else 0f
    val progressColor = when {
        ratio >= 1.0f -> BalanceNegative
        ratio >= 0.8f -> Color(0xFFF59E0B) // Amber warning
        else -> BalancePositive
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onEditBudgetClick() },
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.AccountBalanceWallet, contentDescription = null, tint = progressColor, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("BUDGET TRACKER", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                }
                Text(
                    if (budgetLimit > 0) "${String.format(Locale.US, "%.0f", ratio * 100)}% used" else "Tap to set budget",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (budgetLimit > 0) progressColor else MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            if (budgetLimit > 0) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    Text(
                        "${CurrencyUtil.formatAmount(totalSpent, currency)} spent",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "of ${CurrencyUtil.formatAmount(budgetLimit, currency)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { ratio.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = progressColor,
                )
            } else {
                Text(
                    "Total Spent: ${CurrencyUtil.formatAmount(totalSpent, currency)} • Tap to set a monthly or trip budget target.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun BalancesAndDebtsTab(
    groupDetail: GroupDetail,
    onSettleUpClick: (payer: String?, payee: String?, amount: Double?) -> Unit = { _, _, _ -> },
    onAddMemberClick: () -> Unit = {},
    onShareInviteClick: () -> Unit = {},
    onEditMemberUpi: (Member) -> Unit = {},
    onSetBudgetClick: () -> Unit = {},
    onAddExpenseClick: () -> Unit = {},
    onImportClick: () -> Unit = {},
    onViewAllExpensesClick: () -> Unit = {},
    onExpenseClick: (ExpenseItem) -> Unit = {},
    onAuditLedgerClick: () -> Unit = {}
) {
    val context = LocalContext.current
    val totalSpent = remember(groupDetail.expenses) {
        groupDetail.expenses.filter { !it.isVoided && it.splitType != "SETTLEMENT" }.sumOf { it.totalAmount }
    }
    val mvpPubkey = remember(groupDetail.expenses) {
        val spendMap = mutableMapOf<String, Double>()
        groupDetail.expenses.filter { !it.isVoided && it.splitType != "SETTLEMENT" }.forEach { exp ->
            if (exp.payers.isNotEmpty()) {
                exp.payers.forEach { p ->
                    spendMap[p.userPubkey] = (spendMap[p.userPubkey] ?: 0.0) + p.amount
                }
            } else {
                spendMap[exp.payerPubkey] = (spendMap[exp.payerPubkey] ?: 0.0) + exp.totalAmount
            }
        }
        spendMap.maxByOrNull { it.value }?.key
    }
    val recentActiveExpenses = remember(groupDetail.expenses) {
        groupDetail.expenses.filter { !it.isVoided }.take(3)
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Quick-Start Card when a group only has 1 member
        if (!groupDetail.group.isPersonalSolo && groupDetail.members.size <= 1) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            "👋 Add Friends to Start Splitting!",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            "You can add friends right now by name (even if they don't have the app yet) or share a group invite link.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = onAddMemberClick,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Icon(Icons.Default.PersonAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Add by Name", fontSize = 12.sp)
                            }
                            OutlinedButton(
                                onClick = onShareInviteClick,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Icon(Icons.Default.QrCode, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Invite Link / QR", fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }

        // Budget Progress Bar Card (Always shown in Solo mode or when budget > 0)
        if (groupDetail.group.isPersonalSolo || groupDetail.group.monthlyBudget > 0) {
            item {
                BudgetProgressCard(
                    totalSpent = totalSpent,
                    budgetLimit = groupDetail.group.monthlyBudget,
                    currency = groupDetail.group.currency,
                    onEditBudgetClick = onSetBudgetClick
                )
            }
        }

        // Simplified Settlements Card
        if (!groupDetail.group.isPersonalSolo) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    "SIMPLIFIED SETTLEMENTS",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    "Who Owes Whom",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Button(
                                onClick = { onSettleUpClick(null, null, null) },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text("Settle Up")
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        if (groupDetail.settlements.isEmpty()) {
                            Text(
                                "All balances are squared up! No debts pending.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = BalancePositive
                            )
                        } else {
                            val memberMap = groupDetail.members.associateBy { it.pubkey }
                            groupDetail.settlements.forEach { stl ->
                                val debtorMember = memberMap[stl.fromPubkey]
                                val creditorMember = memberMap[stl.toPubkey]
                                val debtor = debtorMember?.displayName ?: "Member (${stl.fromPubkey.take(4)})"
                                val creditor = creditorMember?.displayName ?: "Member (${stl.toPubkey.take(4)})"
                                val isOwedToUser = creditorMember?.isCurrentUser == true
                                val userIsDebtor = debtorMember?.isCurrentUser == true

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            Icons.AutoMirrored.Filled.ArrowForward,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Column {
                                            Text(
                                                if (userIsDebtor) "You pay $creditor" else if (isOwedToUser) "$debtor pays you" else "$debtor pays $creditor",
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium
                                            )
                                            Text(
                                                CurrencyUtil.formatAmount(stl.amount, groupDetail.group.currency),
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (!userIsDebtor) {
                                            OutlinedButton(
                                                onClick = {
                                                    UpiUtil.sharePaymentReminder(
                                                        context = context,
                                                        debtorName = debtor,
                                                        creditorName = creditor,
                                                        groupName = groupDetail.group.name,
                                                        amount = stl.amount,
                                                        currency = groupDetail.group.currency,
                                                        creditorUpiId = creditorMember?.upiId,
                                                        creditorPhone = creditorMember?.phone,
                                                        debtorPhone = debtorMember?.phone
                                                    )
                                                },
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                                shape = RoundedCornerShape(8.dp),
                                                modifier = Modifier.defaultMinSize(minHeight = 44.dp)
                                            ) {
                                                Icon(
                                                    Icons.Default.NotificationsActive,
                                                    contentDescription = "Send reminder",
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("Remind", style = MaterialTheme.typography.labelMedium)
                                            }
                                        }
                                        Button(
                                            onClick = { onSettleUpClick(stl.fromPubkey, stl.toPubkey, stl.amount) },
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier.defaultMinSize(minHeight = 44.dp)
                                        ) {
                                            Text(if (userIsDebtor) "Settle Up" else "Record Settle", style = MaterialTheme.typography.labelMedium)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Member Balances Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Group Members (${groupDetail.members.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                TextButton(onClick = onAddMemberClick) {
                    Icon(Icons.Default.PersonAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Add Member")
                }
            }
        }

        items(groupDetail.members, key = { it.pubkey }) { member ->
            MemberBalanceRow(
                member = member,
                currency = groupDetail.group.currency,
                isMvp = (mvpPubkey != null && member.pubkey == mvpPubkey && groupDetail.members.size > 1),
                onClick = { onEditMemberUpi(member) }
            )
        }

        // Group Quick Actions Grid (Fills lower half of screen with 1-tap actions)
        item {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                "Group Quick Actions",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                HomeQuickActionTile(
                    emoji = "➕",
                    title = "Add Expense",
                    subtitle = "Log bill • +25 XP",
                    modifier = Modifier.weight(1f),
                    onClick = onAddExpenseClick
                )
                HomeQuickActionTile(
                    emoji = "📲",
                    title = "Invite Friends",
                    subtitle = "QR Code or Link",
                    modifier = Modifier.weight(1f),
                    onClick = onShareInviteClick
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                HomeQuickActionTile(
                    emoji = "📥",
                    title = "Import Sheet",
                    subtitle = "CSV / Excel (.xlsx)",
                    modifier = Modifier.weight(1f),
                    onClick = onImportClick
                )
                HomeQuickActionTile(
                    emoji = "📊",
                    title = "Share Summary",
                    subtitle = "WhatsApp / CSV",
                    modifier = Modifier.weight(1f),
                    onClick = {
                        ExportUtil.shareStatement(context, groupDetail, asCsv = false)
                    }
                )
            }
        }

        // Recent Expenses Preview on Overview / Debts Tab
        if (recentActiveExpenses.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Recent Activity",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    TextButton(onClick = onViewAllExpensesClick) {
                        Text("See All (${groupDetail.expenses.count { !it.isVoided }}) →")
                    }
                }
            }
            items(recentActiveExpenses, key = { it.id }) { exp ->
                ExpenseItemRow(
                    expense = exp,
                    currency = groupDetail.group.currency,
                    onClick = { onExpenseClick(exp) }
                )
            }
        } else {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("🧾", fontSize = 28.sp)
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            "No Expenses Logged Yet",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            "Add your first group bill or import an existing CSV/Excel spreadsheet to start tracking balances.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(onClick = onAddExpenseClick) {
                                Text("+ Add Expense")
                            }
                            OutlinedButton(onClick = onImportClick) {
                                Text("Import CSV/Excel")
                            }
                        }
                    }
                }
            }
        }

        // Cryptographic Ledger Status Footer Card
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onAuditLedgerClick() },
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.Shield,
                            contentDescription = null,
                            tint = BalancePositive,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                "Verified P2P Ledger • ${groupDetail.group.blockCount} Signed Blocks",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                "Tap to inspect cryptographic signatures & block history",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Text(
                        "Audit →",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(80.dp))
        }
    }
}

@Composable
fun MemberBalanceRow(
    member: Member,
    currency: String = "INR",
    isMvp: Boolean = false,
    onClick: () -> Unit = {}
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() },
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        NameUtil.getInitials(member.displayName),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = if (member.isCurrentUser) "${member.displayName} (You)" else member.displayName,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (isMvp) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "👑 MVP",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .background(
                                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                        shape = RoundedCornerShape(8.dp)
                                    )
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    val hasPhone = !member.phone.isNullOrBlank()
                    val hasUpi = !member.upiId.isNullOrBlank()
                    if (hasPhone || hasUpi) {
                        val subtitle = buildList {
                            if (hasPhone) add("📱 ${member.phone}")
                            if (hasUpi) add("UPI: ${member.upiId}")
                        }.joinToString(" • ") + " ✎"
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium
                        )
                    } else {
                        Text(
                            "+ Tap to add Phone / UPI ID",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            val bal = member.netBalance
            val balText = CurrencyUtil.formatBalance(bal, currency)
            val balColor = when {
                bal > 0.01 -> BalancePositive
                bal < -0.01 -> BalanceNegative
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }

            Text(
                text = balText,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = balColor
            )
        }
    }
}

@Composable
fun ExpensesTab(
    groupDetail: GroupDetail,
    onExpenseClick: (ExpenseItem) -> Unit = {},
    onAddExpenseClick: () -> Unit = {},
    onImportClick: () -> Unit = {}
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategoryFilter by remember { mutableStateOf<ExpenseCategory?>(null) }

    val filteredExpenses = remember(groupDetail.expenses, searchQuery, selectedCategoryFilter) {
        groupDetail.expenses.filter { exp ->
            val matchesQuery = searchQuery.isBlank() ||
                    exp.description.contains(searchQuery, ignoreCase = true) ||
                    exp.note.contains(searchQuery, ignoreCase = true) ||
                    exp.payerName.contains(searchQuery, ignoreCase = true)
            val matchesCategory = selectedCategoryFilter == null ||
                    ExpenseCategory.fromName(exp.category) == selectedCategoryFilter
            matchesQuery && matchesCategory
        }
    }

    if (groupDetail.expenses.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("🧾", fontSize = 36.sp)
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        "No Expenses Logged Yet",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        "Split a bill with your group to earn +25 to +45 SplitPoints (XP), or import an existing CSV / Excel sheet in one tap.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(18.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(onClick = onAddExpenseClick) {
                            Text("+ Add Expense")
                        }
                        OutlinedButton(onClick = onImportClick) {
                            Text("Import CSV / Excel")
                        }
                    }
                }
            }
        }
    } else {
        Column(modifier = Modifier.fillMaxSize()) {
            // Search & Category Filter Header
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search expenses, notes, or payer...") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Default.Clear, contentDescription = "Clear")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FilterChip(
                            selected = selectedCategoryFilter == null,
                            onClick = { selectedCategoryFilter = null },
                            label = { Text("All") }
                        )
                    }
                    items(ExpenseCategory.entries) { cat ->
                        FilterChip(
                            selected = selectedCategoryFilter == cat,
                            onClick = {
                                selectedCategoryFilter = if (selectedCategoryFilter == cat) null else cat
                            },
                            label = { Text("${cat.iconEmoji} ${cat.displayName}") }
                        )
                    }
                }
            }

            if (filteredExpenses.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "No expenses match your filter.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(filteredExpenses, key = { it.id }) { expense ->
                        ExpenseItemRow(
                            expense = expense,
                            currency = groupDetail.group.currency,
                            onClick = { onExpenseClick(expense) }
                        )
                    }
                    item {
                        Spacer(modifier = Modifier.height(80.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun ExpenseItemRow(
    expense: ExpenseItem,
    currency: String,
    onClick: () -> Unit = {}
) {
    val dateFormat = remember { SimpleDateFormat("MMM dd, yyyy", Locale.getDefault()) }
    val category = ExpenseCategory.fromName(expense.category)

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() },
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (expense.isVoided) {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
            } else MaterialTheme.colorScheme.surface
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(category.composeColor().copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(category.iconEmoji, fontSize = 20.sp)
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = expense.description,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        textDecoration = if (expense.isVoided) TextDecoration.LineThrough else TextDecoration.None
                    )
                    if (expense.note.isNotBlank()) {
                        Text(
                            text = "“${com.peersplit.app.util.ImportNotes.display(expense.note)}”",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "${expense.payerName} paid ${CurrencyUtil.formatAmount(expense.totalAmount, currency)} • ${dateFormat.format(Date(expense.timestamp))}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = if (expense.isVoided) "Cancelled" else "Tap for details",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (expense.isVoided) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    )
                }
            }

            Column(horizontalAlignment = Alignment.End) {
                if (expense.isVoided) {
                    Text(
                        text = "CANCELLED",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.error
                    )
                } else {
                    val share = expense.userShare
                    val shareText = CurrencyUtil.formatShare(share, currency)
                    val shareColor = when {
                        share > 0.01 -> BalancePositive
                        share < -0.01 -> BalanceNegative
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }

                    Text(
                        text = shareText,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = shareColor
                    )
                    Text(
                        text = if (expense.splitType == "SETTLEMENT") "settled" else if (share > 0.01) "you lent" else if (share < -0.01) "you borrowed" else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
fun AnalyticsTab(
    groupDetail: GroupDetail,
    onSetBudgetClick: () -> Unit = {}
) {
    val currency = groupDetail.group.currency
    val expenses = remember(groupDetail.expenses) {
        groupDetail.expenses.filter { !it.isVoided && it.splitType != "SETTLEMENT" }
    }
    val totalSpend = remember(expenses) { expenses.sumOf { it.totalAmount } }

    if (expenses.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Text(
                "No spending data available yet.\nAdd expenses to see category and member breakdown charts.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
        }
        return
    }

    var selectedChartMode by remember { mutableStateOf(0) } // 0 = Category, 1 = By Person (Payer)
    val chartSweepAnim = remember { Animatable(0f) }
    LaunchedEffect(selectedChartMode, totalSpend) {
        chartSweepAnim.snapTo(0.15f)
        chartSweepAnim.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing)
        )
    }

    val categoryBreakdown = remember(expenses) {
        expenses.groupBy { ExpenseCategory.fromName(it.category) }
            .mapValues { entry -> entry.value.sumOf { it.totalAmount } }
            .toList()
            .sortedByDescending { it.second }
    }

    val memberColors = remember {
        listOf(
            Color(0xFF10B981), // Emerald
            Color(0xFF6366F1), // Indigo
            Color(0xFFF59E0B), // Amber
            Color(0xFFEC4899), // Pink
            Color(0xFF06B6D4), // Cyan
            Color(0xFF8B5CF6), // Violet
            Color(0xFFEF4444), // Rose
            Color(0xFF14B8A6), // Teal
            Color(0xFFF97316), // Orange
            Color(0xFF3B82F6)  // Blue
        )
    }

    val memberBreakdown = remember(expenses, groupDetail.members) {
        val memberMap = groupDetail.members.associateBy { it.pubkey }
        val spendMap = mutableMapOf<String, Double>()
        expenses.forEach { exp ->
            if (exp.payers.isNotEmpty()) {
                exp.payers.forEach { p ->
                    spendMap[p.userPubkey] = (spendMap[p.userPubkey] ?: 0.0) + p.amount
                }
            } else {
                spendMap[exp.payerPubkey] = (spendMap[exp.payerPubkey] ?: 0.0) + exp.totalAmount
            }
        }
        spendMap.toList()
            .sortedByDescending { it.second }
            .mapIndexed { index, (pubkey, amount) ->
                val memberName = memberMap[pubkey]?.displayName ?: "Member (${pubkey.take(4)})"
                val color = memberColors[index % memberColors.size]
                pubkey to Triple(memberName, amount, color)
            }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Budget Progress Bar Card
        item {
            BudgetProgressCard(
                totalSpent = totalSpend,
                budgetLimit = groupDetail.group.monthlyBudget,
                currency = currency,
                onEditBudgetClick = onSetBudgetClick
            )
        }

        // Toggle Pill: By Category vs By Person
        item {
            val catTabBg by animateColorAsState(
                targetValue = if (selectedChartMode == 0) MaterialTheme.colorScheme.primary else Color.Transparent,
                animationSpec = tween(200),
                label = "catTabBg"
            )
            val personTabBg by animateColorAsState(
                targetValue = if (selectedChartMode == 1) MaterialTheme.colorScheme.primary else Color.Transparent,
                animationSpec = tween(200),
                label = "personTabBg"
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(12.dp)
                    )
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Surface(
                    onClick = { selectedChartMode = 0 },
                    shape = RoundedCornerShape(9.dp),
                    color = catTabBg,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(vertical = 8.dp)
                    ) {
                        Text(
                            "🍕 By Category",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (selectedChartMode == 0) FontWeight.Bold else FontWeight.Normal,
                            color = if (selectedChartMode == 0) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Surface(
                    onClick = { selectedChartMode = 1 },
                    shape = RoundedCornerShape(9.dp),
                    color = personTabBg,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(vertical = 8.dp)
                    ) {
                        Text(
                            "👥 By Person",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (selectedChartMode == 1) FontWeight.Bold else FontWeight.Normal,
                            color = if (selectedChartMode == 1) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Visual Donut Chart Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        if (selectedChartMode == 0) "SPENDING BY CATEGORY" else "SPENDING BY PERSON (WHO PAID)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(16.dp))

                    Box(
                        modifier = Modifier.size(200.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        val animMultiplier = chartSweepAnim.value
                        Canvas(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                            var startAngle = -90f
                            if (selectedChartMode == 0) {
                                categoryBreakdown.forEach { (cat, catAmount) ->
                                    val sweep = (if (totalSpend > 0) ((catAmount / totalSpend) * 360f).toFloat() else 0f) * animMultiplier
                                    drawArc(
                                        color = cat.composeColor(),
                                        startAngle = startAngle,
                                        sweepAngle = sweep,
                                        useCenter = false,
                                        style = Stroke(width = 28.dp.toPx(), cap = StrokeCap.Butt)
                                    )
                                    startAngle += sweep
                                }
                            } else {
                                memberBreakdown.forEach { (_, triple) ->
                                    val (_, memberAmount, color) = triple
                                    val sweep = (if (totalSpend > 0) ((memberAmount / totalSpend) * 360f).toFloat() else 0f) * animMultiplier
                                    drawArc(
                                        color = color,
                                        startAngle = startAngle,
                                        sweepAngle = sweep,
                                        useCenter = false,
                                        style = Stroke(width = 28.dp.toPx(), cap = StrokeCap.Butt)
                                    )
                                    startAngle += sweep
                                }
                            }
                        }

                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                "Total Spent",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                CurrencyUtil.formatAmount(totalSpend, currency),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }

        // Breakdown List Header
        item {
            Text(
                if (selectedChartMode == 0) "Category Breakdown" else "Member Contribution Breakdown",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }

        if (selectedChartMode == 0) {
            items(categoryBreakdown, key = { "cat_${it.first.name}" }) { (cat, catAmount) ->
                val percentage = if (totalSpend > 0) (catAmount / totalSpend) * 100 else 0.0
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(cat.composeColor().copy(alpha = 0.15f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(cat.iconEmoji, fontSize = 18.sp)
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(cat.displayName, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    "${String.format(Locale.US, "%.1f", percentage)}% of total",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Text(
                            CurrencyUtil.formatAmount(catAmount, currency),
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                }
            }
        } else {
            items(memberBreakdown, key = { "mem_${it.first}" }) { (_, triple) ->
                val (memberName, memberAmount, color) = triple
                val percentage = if (totalSpend > 0) (memberAmount / totalSpend) * 100 else 0.0
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(color.copy(alpha = 0.2f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    NameUtil.getInitials(memberName),
                                    fontWeight = FontWeight.Bold,
                                    color = color,
                                    fontSize = 14.sp
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(memberName, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    "${String.format(Locale.US, "%.1f", percentage)}% of total paid",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Text(
                            CurrencyUtil.formatAmount(memberAmount, currency),
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(80.dp))
        }
    }
}
