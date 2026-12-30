package me.thenano.yamibo.yamibo_app.model

import kotlinx.serialization.Serializable

/** A missing total is valid when only the next page is known. */
@Serializable
data class PageNav(
    val nextUrl: String? = null,
    val nextPageIndex: Int? = null,
    val prevUrl: String? = null,
    val prevPageIndex: Int? = null,
    val currentPage: Int? = null,
    val totalPages: Int? = null
)
