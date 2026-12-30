package org.iptvnator.androidtv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import kotlinx.coroutines.launch
import org.iptvnator.androidtv.core.model.CatalogueCategory
import org.iptvnator.androidtv.ui.theme.LocalTvPalette

@Composable
fun TvCategoryPickerDialog(
    title: String,
    categories: List<CatalogueCategory>,
    selectedCategoryId: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalTvPalette.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val filterButtonFocus = remember { FocusRequester() }
    val selectedOptionFocus = remember { FocusRequester() }
    val allOptionFocus = remember { FocusRequester() }
    var filterQuery by remember { mutableStateOf("") }
    var showFilterDialog by remember { mutableStateOf(false) }
    var hadFilterDialogOpen by remember { mutableStateOf(false) }
    val filtered = remember(categories, filterQuery) {
        val needle = filterQuery.trim()
        if (needle.isEmpty()) {
            categories
        } else {
            categories.filter { it.name.contains(needle, ignoreCase = true) }
        }
    }
    val selectedListIndex = remember(filtered, selectedCategoryId) {
        if (selectedCategoryId.isBlank()) {
            0
        } else {
            filtered.indexOfFirst { it.id == selectedCategoryId }.let { if (it >= 0) it + 1 else -1 }
        }
    }

    LaunchedEffect(Unit) {
        if (selectedListIndex > 0) {
            listState.scrollToItem((selectedListIndex - 2).coerceAtLeast(0))
        }
        withFrameNanos { }
        withFrameNanos { }
        val target = if (selectedListIndex >= 0) selectedOptionFocus else allOptionFocus
        if (runCatching { target.requestFocus() }.isFailure) {
            runCatching { filterButtonFocus.requestFocus() }
        }
    }

    LaunchedEffect(showFilterDialog, filterQuery) {
        if (showFilterDialog) {
            hadFilterDialogOpen = true
        } else if (hadFilterDialogOpen) {
            hadFilterDialogOpen = false
            listState.scrollToItem(0)
            withFrameNanos { }
            withFrameNanos { }
            runCatching { filterButtonFocus.requestFocus() }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .width(580.dp)
                .heightIn(max = 480.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(palette.surface)
                .border(1.dp, palette.borderSubtle, RoundedCornerShape(16.dp))
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary
                )
                TvBadge(
                    text = "${filtered.size} categories",
                    background = palette.surfaceElevated,
                    contentColor = palette.textSecondary
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TvActionButton(
                    label = if (filterQuery.isBlank()) "Filter Categories" else "Filter: $filterQuery",
                    icon = Icons.Rounded.Search,
                    onClick = { showFilterDialog = true },
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .focusRequester(filterButtonFocus)
                )
                if (filterQuery.isNotBlank()) {
                    TvActionButton(
                        label = "Clear Filter",
                        icon = Icons.Rounded.Close,
                        onClick = {
                            runCatching { filterButtonFocus.requestFocus() }
                            filterQuery = ""
                            scope.launch {
                                listState.scrollToItem(0)
                                withFrameNanos { }
                                runCatching { filterButtonFocus.requestFocus() }
                            }
                        }
                    )
                }
            }
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false),
                contentPadding = PaddingValues(vertical = 6.dp, horizontal = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item(key = "__all__") {
                    CategoryOptionRow(
                        label = "All Categories",
                        selected = selectedCategoryId.isBlank(),
                        modifier = Modifier
                            .focusRequester(allOptionFocus)
                            .then(if (selectedListIndex == 0) Modifier.focusRequester(selectedOptionFocus) else Modifier),
                        onClick = { onSelect("") }
                    )
                }
                itemsIndexed(
                    items = filtered,
                    key = { index, category -> "${index}_${category.id}" }
                ) { index, category ->
                    CategoryOptionRow(
                        label = category.name,
                        selected = selectedCategoryId == category.id,
                        modifier = if (selectedListIndex == index + 1) Modifier.focusRequester(selectedOptionFocus) else Modifier,
                        onClick = { onSelect(category.id) }
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TvActionButton(label = "Close", onClick = onDismiss)
            }
        }
    }

    if (showFilterDialog) {
        TvTextInputDialog(
            title = "Filter Categories",
            initialValue = filterQuery,
            placeholder = "Type part of a category name",
            confirmLabel = "Filter",
            onConfirm = {
                filterQuery = it
                showFilterDialog = false
            },
            onDismiss = { showFilterDialog = false }
        )
    }
}

@Composable
private fun CategoryOptionRow(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val palette = LocalTvPalette.current
    TvFocusableCard(
        onClick = onClick,
        selected = selected,
        focusedScale = 1.02f,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                fontSize = 15.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) palette.accent else palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (selected) {
                Spacer(modifier = Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = "Selected",
                    tint = palette.accent,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
