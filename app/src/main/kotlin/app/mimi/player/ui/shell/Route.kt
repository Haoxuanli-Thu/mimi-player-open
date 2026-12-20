package app.mimi.player.ui.shell

enum class Space { Public, Hidden }

enum class LibraryMode { ThreeDimensional, Classic }

enum class Tab(val label: String) {
    NowPlaying("正在播放"),
    Ost("原声"),
    Ambient("环境音"),
    Works("作品库"),
    Favorites("收藏");

    companion object {
        private val public = listOf(NowPlaying, Ost, Ambient, Favorites)
        private val hidden = listOf(NowPlaying, Works, Favorites)

        fun inSpace(space: Space): List<Tab> = when (space) {
            Space.Public -> public
            Space.Hidden -> hidden
        }
    }
}

sealed interface Route {
    val space: Space

    data class Library(override val space: Space, val tab: Tab) : Route {
        init {
            require(tab != Tab.NowPlaying && tab in Tab.inSpace(space))
        }
    }

    data class Album(val id: String) : Route {
        override val space: Space get() = Space.Public
    }

    data class Game(val id: String, val albumId: String? = null) : Route {
        override val space: Space get() = Space.Public
    }

    data class Search(override val space: Space, val tab: Tab) : Route

    data class Work(val id: String, val initialTrackId: String? = null, val locateTrack: Boolean = false) : Route {
        override val space: Space get() = Space.Hidden
    }

    sealed interface Layer : Route

    data class Player(override val space: Space) : Layer

    data class Settings(override val space: Space) : Layer
}
