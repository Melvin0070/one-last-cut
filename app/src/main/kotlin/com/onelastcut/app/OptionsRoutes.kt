package com.onelastcut.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.onelastcut.core.model.VariantId

@Composable
internal fun OptionsRoute(options: OptionsViewModel, navigation: FirstRunViewModel) {
    LaunchedEffect(options) { options.start() }
    val state by options.state.collectAsState()
    val snapshot = state
    val view = snapshot.board?.let {
        OptionBoardPresenter.present(it, options.cloth, options.orderedSleeve, snapshot.computing, sample = true)
    }
    OptionBoardScreen(
        view = view,
        failed = snapshot.failed,
        onOpen = {
            if (options.select(it)) navigation.openSampleDetail()
        },
        onRetry = options::retry,
        onChangeOrder = null,
        onBack = navigation::back,
    )
}

@Composable
internal fun DetailRoute(options: OptionsViewModel, navigation: FirstRunViewModel) {
    val state by options.state.collectAsState()
    val snapshot = state
    val board = snapshot.board
    val view = board?.let {
        OptionBoardPresenter.present(it, options.cloth, options.orderedSleeve, snapshot.computing, sample = true)
    }
    fun detail(id: VariantId?): DetailView? {
        val row = view?.rows?.singleOrNull { it.id == id && it.showsLayout } ?: return null
        val result = board?.variants?.singleOrNull { it.variant.id == id } ?: return null
        return DetailView(row, ClothPreviewBuilder.build(result.verdict, result.variant, options.pieces, options.cloth))
    }
    val primary = detail(snapshot.selected)
    if (view == null || primary == null) {
        // Nothing selected yet (or the board is gone): fall back to the board instead of drawing an empty detail.
        LaunchedEffect(Unit) { navigation.back() }
        return
    }
    OptionDetailScreen(
        primary = primary,
        second = detail(snapshot.compareWith),
        candidates = view.rows,
        onCompare = options::compare,
        onShowCustomer = null,
        onBack = navigation::back,
    )
}
