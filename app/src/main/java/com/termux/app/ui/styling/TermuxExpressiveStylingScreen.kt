package com.termux.app.ui.styling

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.termux.R
import com.termux.app.styling.STYLING_CUSTOM_ID
import com.termux.app.styling.StylingTab
import com.termux.app.ui.components.ExpressiveDialogSurface
import com.termux.app.ui.components.ObsidianDialogTitle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TermuxExpressiveStylingScreen(
    viewModel: TermuxStylingViewModel,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showResetDialog by remember { mutableStateOf(false) }

    val colorImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importCustomColorScheme(uri)
    }

    val fontImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importCustomFont(uri)
    }

    LaunchedEffect(state.statusMessage) {
        val message = state.statusMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.consumeStatusMessage()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.styling_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = stringResource(R.string.styling_subtitle_counts, state.totalColorCount, state.allFonts.size),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.common_back)
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            if (state.selectedTab == StylingTab.COLORS) {
                                colorImportLauncher.launch(arrayOf("text/plain", "application/octet-stream", "*/*"))
                            } else {
                                fontImportLauncher.launch(arrayOf("font/ttf", "font/otf", "application/x-font-ttf", "application/x-font-opentype", "application/octet-stream"))
                            }
                        },
                        enabled = !state.isLoading && !state.isApplying
                    ) {
                        Icon(
                            imageVector = Icons.Default.UploadFile,
                            contentDescription = if (state.selectedTab == StylingTab.COLORS) {
                                stringResource(R.string.styling_import_color_cd)
                            } else {
                                stringResource(R.string.styling_import_font_cd)
                            }
                        )
                    }
                    IconButton(
                        onClick = { showResetDialog = true },
                        enabled = !state.isLoading
                    ) {
                        Icon(
                            imageVector = Icons.Default.RestartAlt,
                            contentDescription = stringResource(R.string.styling_reset_cd)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background,
        modifier = modifier
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding()
                .padding(horizontal = 14.dp)
        ) {
            val isUltraCompactHeight = maxHeight < 280.dp
            val isCompactHeight = maxHeight < 460.dp

            Column(modifier = Modifier.fillMaxSize()) {
                Spacer(modifier = Modifier.height(6.dp))

                if (!isUltraCompactHeight) {
                    if (isCompactHeight) {
                        CompactTerminalPreviewBar(
                            palette = state.previewPalette,
                            fontFamily = state.previewFontFamily,
                            colorLabel = state.previewColorLabel,
                            fontLabel = state.previewFontLabel,
                            isCustomColor = state.activeColorId == STYLING_CUSTOM_ID,
                            isCustomFont = state.activeFontId == STYLING_CUSTOM_ID
                        )
                    } else {
                        TerminalLivePreviewCard(
                            palette = state.previewPalette,
                            fontFamily = state.previewFontFamily,
                            colorLabel = state.previewColorLabel,
                            fontLabel = state.previewFontLabel,
                            isCustomColor = state.activeColorId == STYLING_CUSTOM_ID,
                            isCustomFont = state.activeFontId == STYLING_CUSTOM_ID
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                }

                StylingTabSwitcher(
                    selectedTab = state.selectedTab,
                    colorCount = state.totalColorCount,
                    fontCount = state.allFonts.size,
                    onSelectTab = viewModel::selectTab
                )

                val showSearchField = state.selectedTab == StylingTab.COLORS || state.allFonts.size > 2
                if (showSearchField) {
                    Spacer(modifier = Modifier.height(8.dp))

                    StylingSearchField(
                        query = state.searchQuery,
                        placeholder = if (state.selectedTab == StylingTab.COLORS) {
                            stringResource(R.string.styling_search_colors_placeholder)
                        } else {
                            stringResource(R.string.styling_search_fonts_placeholder)
                        },
                        onQueryChange = viewModel::updateSearch
                    )
                }

                if (state.selectedTab == StylingTab.COLORS) {
                    Spacer(modifier = Modifier.height(8.dp))
                    ColorFilterRow(
                        selectedFilter = state.colorFilter,
                        onSelectFilter = viewModel::selectColorFilter
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                StylingItemsList(
                    state = state,
                    onSelectColor = viewModel::selectColor,
                    onOpenColorLicense = viewModel::openColorLicense,
                    onSelectFont = viewModel::selectFont,
                    onOpenFontLicense = viewModel::openFontLicense,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }

    if (showResetDialog) {
        ResetStylingDialog(
            onDismiss = { showResetDialog = false },
            onResetColors = {
                showResetDialog = false
                viewModel.resetColorsToDefault()
            },
            onResetFont = {
                showResetDialog = false
                viewModel.resetFontToDefault()
            },
            onResetAll = {
                showResetDialog = false
                viewModel.resetAllToDefault()
            }
        )
    }

    val licenseTitle = state.licenseDialogTitle
    val licenseContent = state.licenseDialogContent
    if (licenseTitle != null && licenseContent != null) {
        ExpressiveDialogSurface(onDismiss = viewModel::dismissLicense) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp)
            ) {
                ObsidianDialogTitle(
                    title = licenseTitle,
                    onClose = viewModel::dismissLicense,
                    closeContentDescription = stringResource(R.string.common_close)
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = licenseContent,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState())
                )
            }
        }
    }
}

@Composable
private fun StylingItemsList(
    state: StylingUiState,
    onSelectColor: (com.termux.app.styling.ColorThemeItem) -> Unit,
    onOpenColorLicense: (com.termux.app.styling.ColorThemeItem) -> Unit,
    onSelectFont: (com.termux.app.styling.FontItem) -> Unit,
    onOpenFontLicense: (com.termux.app.styling.FontItem) -> Unit,
    modifier: Modifier = Modifier
) {
    when {
        state.isLoading -> {
            Box(
                contentAlignment = Alignment.Center,
                modifier = modifier.fillMaxWidth()
            ) {
                CircularProgressIndicator(modifier = Modifier.size(28.dp))
            }
        }
        state.selectedTab == StylingTab.COLORS -> {
            if (state.filteredColors.isEmpty()) {
                EmptyStylingResult(
                    message = stringResource(R.string.styling_empty_colors),
                    modifier = modifier
                )
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = modifier.fillMaxWidth()
                ) {
                    items(
                        items = state.filteredColors,
                        key = { it.id },
                        contentType = { "color" }
                    ) { item ->
                        ColorThemeRow(
                            item = item,
                            isSelected = item.id == state.activeColorId,
                            onSelect = onSelectColor,
                            onLicenseClick = onOpenColorLicense
                        )
                    }
                }
            }
        }
        else -> {
            if (state.filteredFonts.isEmpty()) {
                EmptyStylingResult(
                    message = stringResource(R.string.styling_empty_fonts),
                    modifier = modifier
                )
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = modifier.fillMaxWidth()
                ) {
                    items(
                        items = state.filteredFonts,
                        key = { it.id },
                        contentType = { "font" }
                    ) { item ->
                        FontItemRow(
                            item = item,
                            isSelected = item.id == state.activeFontId,
                            onSelect = onSelectFont,
                            onLicenseClick = onOpenFontLicense
                        )
                    }
                }
            }
        }
    }
}
