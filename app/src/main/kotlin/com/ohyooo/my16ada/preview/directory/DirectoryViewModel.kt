package com.ohyooo.my16ada.preview.directory

import com.ohyooo.my16ada.preview.BaseViewModel
import com.ohyooo.my16ada.preview.ReviewRoute
import com.ohyooo.my16ada.preview.ReviewRoute.INTERFACE_CATALOG

internal const val DIRECTORY_PAGE_SIZE = 40

internal data class DirectoryFilter(val group: String? = null, val query: String = "") {
    private val resource = group?.toIntOrNull()
    fun includes(section: Int): Boolean = group == null || resource == section
    fun includes(label: String): Boolean = label.contains(query, ignoreCase = true)
}

internal data class DirectoryPageUi(
    val filter: DirectoryFilter = DirectoryFilter(),
    val productLimit: Int = DIRECTORY_PAGE_SIZE,
)

internal enum class DirectoryLoad { IDLE, LOADING, FAILED }

internal data class DirectoryUi(
    val pages: Map<ReviewRoute, DirectoryPageUi> = emptyMap(),
    val selected: Map<ReviewRoute, String> = emptyMap(),
    val nextOffset: Int? = 0,
    val load: DirectoryLoad = DirectoryLoad.IDLE,
) {
    fun page(route: ReviewRoute): DirectoryPageUi = pages[route] ?: emptyPage

    companion object {
        private val emptyPage = DirectoryPageUi()
    }
}

internal sealed interface DirectoryIntent {
    sealed interface ChangeFilter : DirectoryIntent {
        val route: ReviewRoute
        fun applyTo(filter: DirectoryFilter): DirectoryFilter
    }

    data class Group(override val route: ReviewRoute, val key: String?) : ChangeFilter {
        override fun applyTo(filter: DirectoryFilter) = filter.copy(group = key)
    }
    data class Search(override val route: ReviewRoute, val text: String) : ChangeFilter {
        override fun applyTo(filter: DirectoryFilter) = filter.copy(query = text.trim())
    }
    data class Select(val detail: ReviewRoute, val id: String) : DirectoryIntent
    data class More(val route: ReviewRoute, val debounce: Boolean = false) : DirectoryIntent
    data class Reveal(val route: ReviewRoute, val index: Int) : DirectoryIntent
    data class PageLoaded(val nextOffset: Int?) : DirectoryIntent
    data object PageFailed : DirectoryIntent
    data object CancelLoad : DirectoryIntent
    data object ReadSelected : DirectoryIntent
}

internal sealed interface DirectoryEffect {
    data class Load(val filter: DirectoryFilter, val offset: Int, val debounce: Boolean) : DirectoryEffect
    data class Read(val id: String) : DirectoryEffect
}


internal class DirectoryViewModel : BaseViewModel<DirectoryUi>(DirectoryUi()) {
    @IgnorableReturnValue
    fun dispatch(intent: DirectoryIntent): DirectoryEffect? {
        val ui = state.value
        val next = when (intent) {
            is DirectoryIntent.ChangeFilter -> changeFilter(ui, intent.route, intent.applyTo(ui.page(intent.route).filter))
            is DirectoryIntent.Select -> {
                if (ui.selected[intent.detail] == intent.id) return null
                ui.copy(selected = ui.selected + (intent.detail to intent.id))
            }
            is DirectoryIntent.More -> if (intent.route == INTERFACE_CATALOG) {
                val offset = ui.nextOffset ?: return null
                if (ui.load == DirectoryLoad.LOADING) return null
                setState(ui.copy(load = DirectoryLoad.LOADING))
                return DirectoryEffect.Load(ui.page(intent.route).filter, offset, intent.debounce)
            } else {
                val page = ui.page(intent.route)
                ui.withPage(intent.route, page.copy(productLimit = page.productLimit + DIRECTORY_PAGE_SIZE))
            }
            is DirectoryIntent.Reveal -> {
                val page = ui.page(intent.route)
                if (intent.index < page.productLimit) return null
                ui.withPage(intent.route, page.copy(productLimit = (intent.index / DIRECTORY_PAGE_SIZE + 1) * DIRECTORY_PAGE_SIZE))
            }
            is DirectoryIntent.PageLoaded -> ui.copy(load = DirectoryLoad.IDLE, nextOffset = intent.nextOffset)
            DirectoryIntent.PageFailed -> ui.copy(load = DirectoryLoad.FAILED)
            DirectoryIntent.CancelLoad -> if (ui.load == DirectoryLoad.LOADING) ui.copy(load = DirectoryLoad.IDLE) else ui
            DirectoryIntent.ReadSelected -> return ui.selected[ReviewRoute.INTERFACE_DETAILS]?.let(DirectoryEffect::Read)
        }
        if (next !== ui) setState(next)
        return null
    }

    private fun changeFilter(ui: DirectoryUi, route: ReviewRoute, filter: DirectoryFilter): DirectoryUi {
        if (filter == ui.page(route).filter) return ui
        val next = ui.withPage(route, DirectoryPageUi(filter))
        return if (route == INTERFACE_CATALOG) next.copy(nextOffset = 0, load = DirectoryLoad.IDLE) else next
    }

    private fun DirectoryUi.withPage(route: ReviewRoute, page: DirectoryPageUi) =
        copy(pages = pages + (route to page))
}
