package com.example.voicedialauto.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.voicedialauto.R
import com.example.voicedialauto.contacts.AccountSelection
import com.example.voicedialauto.contacts.AccountSource
import com.example.voicedialauto.contacts.ContactFilter
import com.example.voicedialauto.contacts.ContactsCache
import com.example.voicedialauto.contacts.LabelSource
import com.example.voicedialauto.util.Prefs

/**
 * Settings → אנשי קשר: choose which people are shown/matched — has-phone-only switch,
 * real accounts/labels (shadow accounts like WhatsApp/Telegram/Me are never shown and
 * never a filter source, SPEC §6a), plus a hand-written exclusion list. Every change
 * is saved immediately and re-applied to the in-memory cache through the one visibility
 * function, so phone and Android Auto matching and the counts update at once.
 */
@Composable
fun ContactFilterSettings(
    prefs: Prefs,
    onChanged: () -> Unit,
) {
    val context = LocalContext.current
    val hasPermission = remember {
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED
    }
    var accounts by remember { mutableStateOf(ContactsCache.accounts) }
    var loading by remember { mutableStateOf(hasPermission && accounts.isEmpty()) }
    var deselected by remember { mutableStateOf(prefs.deselectedContactSources) }
    var excluded by remember { mutableStateOf(prefs.excludedContactNames) }
    var hasPhoneOnly by remember { mutableStateOf(prefs.hasPhoneOnlyContacts) }
    var shownCount by remember { mutableIntStateOf(ContactsCache.count) }
    var totalCount by remember { mutableIntStateOf(ContactsCache.totalCount) }
    var shadowOnlyCount by remember { mutableIntStateOf(ContactsCache.shadowOnlyCount) }
    var expandedKeys by remember { mutableStateOf<Set<String>>(emptySet()) }

    LaunchedEffect(Unit) {
        if (hasPermission) {
            ContactsCache.refresh(context) {
                accounts = ContactsCache.accounts
                shownCount = ContactsCache.count
                totalCount = ContactsCache.totalCount
                shadowOnlyCount = ContactsCache.shadowOnlyCount
                loading = false
            }
        }
    }

    fun reapply() {
        val shown = ContactsCache.applyFilter(context)
        if (shown >= 0) {
            shownCount = shown
            accounts = ContactsCache.accounts
            shadowOnlyCount = ContactsCache.shadowOnlyCount
        }
        totalCount = ContactsCache.totalCount
        onChanged()
    }

    fun applySelection(newDeselected: Set<String>) {
        deselected = newDeselected
        prefs.deselectedContactSources = newDeselected
        reapply()
    }

    fun applyExcluded(newExcluded: List<String>) {
        excluded = newExcluded
        prefs.excludedContactNames = newExcluded
        reapply()
    }

    fun applyHasPhoneOnly(value: Boolean) {
        hasPhoneOnly = value
        prefs.hasPhoneOnlyContacts = value
        reapply()
    }

    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        SettingsGroup(title = stringResource(R.string.st_filter_title)) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(4.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { applyHasPhoneOnly(!hasPhoneOnly) }
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.st_filter_has_phone_only),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.st_filter_has_phone_only_sum),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(checked = hasPhoneOnly, onCheckedChange = { applyHasPhoneOnly(it) })
                }
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(4.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
                    Text(
                        text = stringResource(R.string.st_filter_sum),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilledTonalButton(
                            onClick = { applySelection(ContactFilter.selectAll()) },
                            enabled = hasPermission && deselected.isNotEmpty(),
                        ) {
                            Text(stringResource(R.string.st_filter_select_all))
                        }
                        OutlinedButton(
                            onClick = { applySelection(ContactFilter.deselectAll(accounts)) },
                            enabled = hasPermission && accounts.isNotEmpty() &&
                                accounts.any { account ->
                                    ContactFilter.accountSelection(account, deselected) !=
                                        AccountSelection.NONE
                                },
                        ) {
                            Text(stringResource(R.string.st_filter_clear))
                        }
                    }
                    if (hasPermission && totalCount > 0) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = stringResource(
                                R.string.st_filter_shown, shownCount, totalCount,
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }

            if (hasPermission && !loading) {
                Text(
                    text = stringResource(R.string.st_filter_shadow_info) +
                        if (shadowOnlyCount > 0) {
                            " " + stringResource(R.string.st_filter_shadow_only, shadowOnlyCount)
                        } else {
                            ""
                        },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }

            when {
                !hasPermission -> FilterMessageRow(
                    text = stringResource(R.string.st_filter_no_permission),
                    actionLabel = stringResource(R.string.st_filter_open_settings),
                    onAction = {
                        runCatching {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", context.packageName, null),
                                ),
                            )
                        }
                    },
                )
                loading -> Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(Modifier.size(22.dp))
                        Spacer(Modifier.width(14.dp))
                        Text(
                            text = stringResource(R.string.st_filter_loading),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                accounts.isEmpty() -> FilterMessageRow(
                    text = stringResource(R.string.st_filter_empty),
                )
                else -> {
                    if (totalCount > 0 && shownCount == 0) {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = RoundedCornerShape(4.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.WarningAmber,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                )
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    text = stringResource(R.string.st_filter_none_selected),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                )
                            }
                        }
                    }
                    accounts.forEach { account ->
                        AccountRow(
                            account = account,
                            deselected = deselected,
                            expanded = account.key in expandedKeys,
                            onToggleAccount = {
                                applySelection(ContactFilter.toggleAccount(account, deselected))
                            },
                            onToggleLabel = { label ->
                                applySelection(ContactFilter.toggleLabel(label, deselected))
                            },
                            onToggleExpanded = {
                                expandedKeys = if (account.key in expandedKeys) {
                                    expandedKeys - account.key
                                } else {
                                    expandedKeys + account.key
                                }
                            },
                        )
                    }
                }
            }
        }

        ExcludedNamesGroup(
            excluded = excluded,
            onAdd = { name -> applyExcluded(name) },
            onRemove = { name -> applyExcluded(excluded - name) },
        )
    }
}

@Composable
private fun FilterMessageRow(
    text: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(4.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (actionLabel != null && onAction != null) {
                Spacer(Modifier.height(10.dp))
                FilledTonalButton(onClick = onAction) { Text(actionLabel) }
            }
        }
    }
}

@Composable
private fun AccountRow(
    account: AccountSource,
    deselected: Set<String>,
    expanded: Boolean,
    onToggleAccount: () -> Unit,
    onToggleLabel: (LabelSource) -> Unit,
    onToggleExpanded: () -> Unit,
) {
    val selection = ContactFilter.accountSelection(account, deselected)
    val checkState = when (selection) {
        AccountSelection.ALL -> ToggleableState.On
        AccountSelection.NONE -> ToggleableState.Off
        AccountSelection.PARTIAL -> ToggleableState.Indeterminate
    }
    val hasLabels = account.realLabels.isNotEmpty()
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = ExpressiveMotion.spatialSpec(),
        label = "account_expand_arrow",
    )

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(4.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (hasLabels) Modifier.clickable(onClick = onToggleExpanded)
                        else Modifier,
                    )
                    .padding(start = 8.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TriStateCheckbox(state = checkState, onClick = onToggleAccount)
                Column(Modifier.weight(1f)) {
                    Text(
                        text = account.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (account.typeLabel != account.title) {
                        Text(
                            text = account.typeLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
                CountBadge(account.contactCount)
                if (hasLabels) {
                    IconButton(onClick = onToggleExpanded) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = stringResource(
                                if (expanded) R.string.st_filter_collapse
                                else R.string.st_filter_expand,
                                account.title,
                            ),
                            modifier = Modifier.rotate(arrowRotation),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = expanded && hasLabels,
                enter = expandVertically(
                    animationSpec = ExpressiveMotion.spatialSpec(),
                ) + fadeIn(animationSpec = ExpressiveMotion.effectsSpec()),
                exit = shrinkVertically(
                    animationSpec = ExpressiveMotion.spatialSpec(),
                ) + fadeOut(animationSpec = ExpressiveMotion.effectsSpec()),
            ) {
                Column(Modifier.padding(bottom = 8.dp)) {
                    account.labels.forEach { label ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onToggleLabel(label) }
                                .padding(start = 40.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = label.key !in deselected,
                                onCheckedChange = { onToggleLabel(label) },
                            )
                            Text(
                                text = label.title,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(10.dp))
                            CountBadge(label.contactCount)
                            if (hasLabels) Spacer(Modifier.width(48.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CountBadge(count: Int) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = RoundedCornerShape(12.dp),
    ) {
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun ExcludedNamesGroup(
    excluded: List<String>,
    onAdd: (List<String>) -> Unit,
    onRemove: (String) -> Unit,
) {
    var input by remember { mutableStateOf("") }
    var duplicate by remember { mutableStateOf(false) }

    fun submit() {
        val updated = ContactFilter.addExclusion(excluded, input)
        if (updated == null) {
            duplicate = input.isNotBlank()
        } else {
            duplicate = false
            input = ""
            onAdd(updated)
        }
    }

    SettingsGroup(title = stringResource(R.string.st_excluded_title)) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(4.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Block,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = stringResource(R.string.st_excluded_sum),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = {
                            input = it
                            duplicate = false
                        },
                        label = { Text(stringResource(R.string.st_excluded_hint)) },
                        singleLine = true,
                        isError = duplicate,
                        supportingText = if (duplicate) {
                            { Text(stringResource(R.string.st_excluded_duplicate)) }
                        } else {
                            null
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submit() }),
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(12.dp))
                    Button(onClick = { submit() }, enabled = input.isNotBlank()) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.st_excluded_add))
                    }
                }
                Spacer(Modifier.height(12.dp))
                if (excluded.isEmpty()) {
                    Text(
                        text = stringResource(R.string.st_excluded_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        excluded.forEach { name ->
                            InputChip(
                                selected = false,
                                onClick = { onRemove(name) },
                                label = {
                                    Text(
                                        text = name,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                trailingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = stringResource(
                                            R.string.st_excluded_remove, name,
                                        ),
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
