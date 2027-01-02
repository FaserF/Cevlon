// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.ui

import de.faserf.cinemaproto.api.LibraryView
import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryBrowseTabHelperTest {
    @Test
    fun libraryIncludeItemTypes_mapsSeriesMoviesAndMixedLibraries() {
        assertEquals(
            listOf("Series"),
            libraryIncludeItemTypes(LibraryView(id = "1", serverId = "s", name = "Serien", collectionType = "tvshows")),
        )
        assertEquals(
            listOf("Series"),
            libraryIncludeItemTypes(LibraryView(id = "2", serverId = "s", name = "Anime Shows", collectionType = null)),
        )
        assertEquals(
            listOf("Movie"),
            libraryIncludeItemTypes(LibraryView(id = "3", serverId = "s", name = "Filme", collectionType = "movies")),
        )
        assertEquals(
            listOf("Movie"),
            libraryIncludeItemTypes(LibraryView(id = "4", serverId = "s", name = "UHD Movies", collectionType = null)),
        )
        assertEquals(
            emptyList<String>(),
            libraryIncludeItemTypes(LibraryView(id = "5", serverId = "s", name = "Archive", collectionType = "homevideos")),
        )
        assertEquals(
            listOf("Movie"),
            libraryIncludeItemTypes(LibraryView(id = "6", serverId = "s", name = "Talk Show Movies", collectionType = "movies")),
        )
        assertEquals(
            emptyList<String>(),
            libraryIncludeItemTypes(LibraryView(id = "7", serverId = "s", name = "Family Film", collectionType = "homevideos")),
        )
    }
}
