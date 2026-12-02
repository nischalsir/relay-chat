package com.talkora.core.testing

import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.Gif
import com.talkora.core.contracts.GifKind
import com.talkora.core.contracts.GifPage
import com.talkora.core.contracts.GifSearch

/** No provider in the preview: an empty shelf that still answers. */
class InMemoryGifs(override val available: Boolean = false) : GifSearch {
    val sharedSlugs = mutableListOf<String>()

    override suspend fun trending(kind: GifKind, page: Int): AppResult<GifPage> = AppResult.Success(GifPage(emptyList(), false))

    override suspend fun search(kind: GifKind, query: String, page: Int): AppResult<GifPage> = AppResult.Success(GifPage(emptyList(), false))

    override suspend fun shared(gif: Gif, query: String?) {
        gif.slug?.let(sharedSlugs::add)
    }
}
