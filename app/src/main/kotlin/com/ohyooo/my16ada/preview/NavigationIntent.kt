package com.ohyooo.my16ada.preview

internal sealed interface NavigationIntent {
    data class Open(val route: ReviewRoute) : NavigationIntent
    data class Rail(val item: RailDestination, val parent: RailDestination?) : NavigationIntent
    data class Review(val route: ReviewRoute) : NavigationIntent
}
