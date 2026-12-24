package com.cndrih.cnai.ui.screens.permissions

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.cndrih.cnai.R
import com.cndrih.cnai.ui.components.ScaffoldPage
import com.cndrih.cnai.ui.components.color
import com.cndrih.cnai.ui.components.label
import com.cndrih.cnai.ui.model.PermissionGroupUi
import com.cndrih.cnai.ui.model.PermissionHealthAction
import com.cndrih.cnai.ui.model.PermissionHealthItemUi
import com.cndrih.cnai.ui.model.PermissionHealthUiState
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun PermissionHealthScreen(
    state: PermissionHealthUiState,
    onAction: (PermissionHealthAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    ScaffoldPage(
        title = stringResource(R.string.ui_permission_health_3048bb),
        onBack = { onAction(PermissionHealthAction.NavigateBack) },
        modifier = modifier,
    ) {
        PermissionGroupUi.entries.forEach { group ->
            val groupItems = state.items.filter { it.group == group }
            if (groupItems.isNotEmpty()) {
                item(key = "group_${group.name}") {
                    SmallTitle(stringResource(group.titleRes()))
                    Card(
                        modifier = Modifier
                            .padding(horizontal = 12.dp)
                            .padding(bottom = 12.dp),
                    ) {
                        groupItems.forEach { item ->
                            PermissionItemRow(
                                item = item,
                                onActionClick = { onAction(PermissionHealthAction.OpenItemAction(item.id)) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionItemRow(
    item: PermissionHealthItemUi,
    onActionClick: () -> Unit,
) {
    ArrowPreference(
        title = item.title,
        summary = item.summary.takeIf { it.isNotBlank() },
        endActions = {
            Text(
                text = item.status.label(),
                fontSize = MiuixTheme.textStyles.body2.fontSize,
                color = item.status.color(),
            )
        },
        onClick = onActionClick,
    )
}

@StringRes
private fun PermissionGroupUi.titleRes(): Int = when (this) {
    PermissionGroupUi.Core -> R.string.permissions_group_core
    PermissionGroupUi.Data -> R.string.permissions_group_data
    PermissionGroupUi.Advanced -> R.string.permissions_group_advanced
}
