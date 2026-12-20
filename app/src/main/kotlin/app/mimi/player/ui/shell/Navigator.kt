package app.mimi.player.ui.shell

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

@ConsistentCopyVisibility
data class NavEntry internal constructor(val id: Long, val route: Route)

enum class NavigationChange { Initial, Tab, Forward, Back, Space }

@ConsistentCopyVisibility
data class NavigationState internal constructor(
    val space: Space,
    val selectedTab: Tab,
    val pages: List<NavEntry>,
    val layers: List<NavEntry>,
    val privacyGeneration: Long,
    val change: NavigationChange = NavigationChange.Initial,
    val tabDirection: Int = 0,
) {
    val page: NavEntry get() = pages.last()
    val top: NavEntry get() = layers.lastOrNull() ?: page
    val canGoBack: Boolean get() = layers.isNotEmpty() || pages.size > 1
}

/** Mutations run on the UI thread. Hidden entry is called only after the core authorizes it. */
class Navigator(initialPublicTab: Tab = Tab.Ost) {
    internal var beforePlayerPop: (() -> Boolean)? = null
    internal var beforePagePop: ((NavEntry, NavEntry) -> Unit)? = null
    private var nextId = 0L
    private val libraryEntries = mutableMapOf<Route.Library, NavEntry>()
    private var hiddenEpoch: Long? = null
    private var publicTab = initialPublicTab
    private val mutableState = MutableStateFlow(
        rootState(Space.Public, initialPublicTab, privacyGeneration = 0),
    )
    val state: StateFlow<NavigationState> = mutableState.asStateFlow()

    internal fun adjacentLibraryEntries(active: NavEntry): List<NavEntry> {
        if (active != state.value.page || active.route !is Route.Library) return emptyList()
        val space = active.route.space
        return Tab.inSpace(space).mapNotNull { tab ->
            if (tab == Tab.NowPlaying || tab == active.route.tab) null else libraryEntry(space, tab)
        }
    }

    fun selectTab(tab: Tab): NavEntry? {
        val current = state.value
        val tabs = Tab.inSpace(current.space)
        if (tab !in tabs) return null
        if (tab == Tab.NowPlaying) return push(Route.Player(current.space))
        if (tab == current.selectedTab && current.pages.size == 1 && current.layers.isEmpty()) {
            return current.page
        }

        val next = libraryEntry(current.space, tab)
        if (current.space == Space.Public) publicTab = tab
        mutableState.value = current.copy(
            selectedTab = tab,
            pages = listOf(next),
            layers = emptyList(),
            change = NavigationChange.Tab,
            tabDirection = tabs.indexOf(tab).compareTo(tabs.indexOf(current.selectedTab)),
        )
        return next
    }

    fun push(route: Route): NavEntry? {
        val current = state.value
        if (route.space != current.space) return null
        if (route is Route.Library) return selectTab(route.tab)
        if (current.top.route == route) return current.top
        if (current.page.route == route) {
            mutableState.value = current.copy(layers = emptyList(), change = NavigationChange.Back, tabDirection = 0)
            return current.page
        }

        val next = entry(route)
        mutableState.value = if (route is Route.Layer) {
            current.copy(layers = current.layers + next, change = NavigationChange.Forward, tabDirection = 0)
        } else {
            current.copy(
                pages = current.pages + next,
                layers = emptyList(),
                change = NavigationChange.Forward,
                tabDirection = 0,
            )
        }
        return next
    }

    fun openSettings(): NavEntry? = push(Route.Settings(state.value.space))

    fun back(): Boolean {
        if (state.value.top.route is Route.Player && beforePlayerPop?.invoke() == true) return true
        return pop()
    }

    internal fun popFieldPlayer() {
        if (state.value.top.route is Route.Player) pop()
    }

    private fun pop(): Boolean {
        val current = state.value
        val previous = when {
            current.layers.isNotEmpty() -> current.copy(layers = current.layers.dropLast(1), change = NavigationChange.Back)
            current.pages.size > 1 -> current.copy(pages = current.pages.dropLast(1), change = NavigationChange.Back)
            else -> {
                if (current.space != Space.Hidden || current.selectedTab == Tab.Works) return false
                selectTab(Tab.Works)
                return true
            }
        }
        if (current.page != previous.page) beforePagePop?.invoke(current.page, previous.page)
        mutableState.value = previous.copy(tabDirection = 0)
        return true
    }

    fun enterHidden(epoch: Long = 0) {
        val current = state.value
        if (current.space == Space.Hidden && hiddenEpoch == epoch) return
        val nextGeneration = if (current.space == Space.Hidden) {
            libraryEntries.keys.removeAll { it.space == Space.Hidden }
            current.privacyGeneration + 1
        } else current.privacyGeneration
        hiddenEpoch = epoch
        mutableState.value = rootState(Space.Hidden, Tab.Works, nextGeneration)
    }

    /** Clear every hidden entry before the next frame, including suspended transitions. */
    fun lockHidden() {
        val current = state.value
        if (current.space == Space.Public) return
        hiddenEpoch = null
        libraryEntries.keys.removeAll { it.space == Space.Hidden }
        mutableState.value = rootState(Space.Public, publicTab, current.privacyGeneration + 1)
    }

    private fun rootState(space: Space, tab: Tab, privacyGeneration: Long) = NavigationState(
        space = space,
        selectedTab = tab,
        pages = listOf(libraryEntry(space, tab)),
        layers = emptyList(),
        privacyGeneration = privacyGeneration,
        change = NavigationChange.Space,
    )

    private fun entry(route: Route) = NavEntry(++nextId, route)

    private fun libraryEntry(space: Space, tab: Tab): NavEntry {
        val route = Route.Library(space, tab)
        return libraryEntries.getOrPut(route) { entry(route) }
    }
}
