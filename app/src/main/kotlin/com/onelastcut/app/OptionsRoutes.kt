package com.onelastcut.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.onelastcut.core.model.VariantId

@Composable
internal fun OptionsRoute(options: OptionsViewModel, navigation: StoryNavigationViewModel) {
    LaunchedEffect(Unit) { options.start() }
    val state by options.state.collectAsState()
    val view = state.board?.let {
        OptionBoardPresenter.present(it, options.cloth, options.orderedSleeve, state.computing)
    }
    OptionBoardScreen(
        view = view,
        onOpen = {
            options.select(it)
            navigation.act(StoryAction.OPEN_OPTION)
        },
        onRetry = options::retry,
        onChangeOrder = { navigation.act(StoryAction.CHANGE_ORDER) },
        onBack = navigation::back,
    )
}

@Composable
internal fun DetailRoute(options: OptionsViewModel, navigation: StoryNavigationViewModel) {
    val state by options.state.collectAsState()
    val board = state.board
    val view = board?.let { OptionBoardPresenter.present(it, options.cloth, options.orderedSleeve, state.computing) }
    val selected = state.selected ?: view?.rows?.firstOrNull { it.showsLayout }?.id
    fun detail(id: VariantId?): DetailView? {
        val row = view?.rows?.firstOrNull { it.id == id } ?: return null
        val result = board.variants.first { it.variant.id == id }
        return DetailView(row, ClothPreviewBuilder.build(result.verdict, result.variant, options.pieces, options.cloth))
    }
    val primary = detail(selected)
    if (view == null || primary == null) {
        // Nothing selected yet (or the board is gone): fall back to the board instead of drawing an empty detail.
        LaunchedEffect(Unit) { navigation.back() }
        return
    }
    OptionDetailScreen(
        primary = primary,
        second = detail(state.compareWith),
        candidates = view.rows,
        onCompare = options::compare,
        onShowCustomer = { navigation.act(StoryAction.SHOW_CUSTOMER) },
        onBack = navigation::back,
    )
}
