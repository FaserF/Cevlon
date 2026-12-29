// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.ui

import de.faserf.cinemaproto.api.LibraryView
import org.junit.Assert.assertEquals
import org.junit.Test

class CinemaDefaultLibraryTest {
    private val sampleLibraries = listOf(
        LibraryView(id = "lib-books", serverId = "s1", name = "Bücher und Mangas", collectionType = "books"),
        LibraryView(id = "lib-music", serverId = "s1", name = "YouTube Music", collectionType = "music"),
        LibraryView(id = "lib-movies", serverId = "s1", name = "Filme", collectionType = "movies"),
        LibraryView(id = "lib-series", serverId = "s1", name = "Serien", collectionType = "tvshows"),
    )

    @Test
    fun defaultSelectionPrefersMoviesOverBooksAndMusic() {
        assertEquals("lib-movies", pickDefaultCinemaLibrary(sampleLibraries, null)?.id)
        assertEquals("lib-movies", pickDefaultCinemaLibrary(sampleLibraries, "")?.id)
    }

    @Test
    fun defaultSelectionFallsBackToTvShowsWhenNoMoviesLibrary() {
        val libs = sampleLibraries.filterNot { it.id == "lib-movies" }
        assertEquals("lib-series", pickDefaultCinemaLibrary(libs, null)?.id)
    }

    @Test
    fun explicitFiltersSelectMatchingLibraryType() {
        assertEquals("lib-movies", pickDefaultCinemaLibrary(sampleLibraries, "movies")?.id)
        assertEquals("lib-series", pickDefaultCinemaLibrary(sampleLibraries, "series")?.id)
    }

    @Test
    fun skipsNonMediaLibrariesByNameEvenWhenCollectionTypeIsNull() {
        val libs = listOf(
            LibraryView(id = "lib-manga", serverId = "s1", name = "Manga", collectionType = null),
            LibraryView(id = "lib-anime", serverId = "s1", name = "Anime", collectionType = null),
        )
        assertEquals("lib-anime", pickDefaultCinemaLibrary(libs, null)?.id)
    }
}
