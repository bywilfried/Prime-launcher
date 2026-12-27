package app.lawnchair.search.algorithms

import app.lawnchair.prime.search.PrimeSearchResultPreferences
import app.lawnchair.prime.search.PrimeSearchCategoryPresentation

import android.content.Context
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.search.adapter.SearchLinksTarget
import app.lawnchair.search.adapter.SearchTargetCompat
import app.lawnchair.search.adapter.SearchTargetFactory
import app.lawnchair.search.algorithms.engine.ActionsSectionBuilder
import app.lawnchair.search.algorithms.engine.AppsAndShortcutsSectionBuilder
import app.lawnchair.search.algorithms.engine.PrimeAppsAndShortcutsSectionBuilder
import app.lawnchair.search.algorithms.engine.CalculationSectionBuilder
import app.lawnchair.search.algorithms.engine.ContactsSectionBuilder
import app.lawnchair.search.algorithms.engine.EmptyStateSectionBuilder
import app.lawnchair.search.algorithms.engine.PrimeEntriesSectionBuilder
import app.lawnchair.search.algorithms.engine.FilesSectionBuilder
import app.lawnchair.search.algorithms.engine.HistorySectionBuilder
import app.lawnchair.search.algorithms.engine.SearchProvider
import app.lawnchair.search.algorithms.engine.SearchResult
import app.lawnchair.search.algorithms.engine.SearchSettingsSectionBuilder
import app.lawnchair.search.algorithms.engine.SectionBuilder
import app.lawnchair.search.algorithms.engine.SettingsSectionBuilder
import app.lawnchair.search.algorithms.engine.WebSuggestionsSectionBuilder
import app.lawnchair.search.algorithms.engine.provider.CalculatorSearchProvider
import app.lawnchair.search.algorithms.engine.provider.ContactsSearchProvider
import app.lawnchair.search.algorithms.engine.provider.FileSearchProvider
import app.lawnchair.search.algorithms.engine.provider.HistorySearchProvider
import app.lawnchair.search.algorithms.engine.provider.SettingsSearchProvider
import app.lawnchair.search.algorithms.engine.provider.ShortcutSearchProvider
import app.lawnchair.search.algorithms.engine.provider.apps.AppSearchProvider
import app.lawnchair.search.algorithms.engine.provider.web.CustomWebSearchProvider
import app.lawnchair.search.algorithms.engine.provider.web.WebSuggestionProvider
import com.android.launcher3.model.AllAppsList
import com.android.launcher3.LauncherAppState
import com.android.launcher3.R
import com.android.launcher3.allapps.BaseAllAppsAdapter
import com.android.launcher3.search.SearchCallback
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.os.SystemClock

class LawnchairLocalSearchAlgorithm(
    context: Context,
    private val primeSearch: Boolean = false,
    /** Reuse Prime Search's matching/providers while retaining the drawer's own result filtering and actions. */
    private val primeMatching: Boolean = primeSearch,
    private val expandedAppResults: Boolean = false,
    private val preferenceSurface: PrimeSearchResultPreferences.Surface =
        if (primeSearch) PrimeSearchResultPreferences.Surface.PRIME_SEARCH
        else PrimeSearchResultPreferences.Surface.DRAWER,
) : LawnchairSearchAlgorithm(context) {

    private val appState = LauncherAppState.getInstance(context)

    private val coroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var currentJob: Job? = null
    private var modelRetryJob: Job? = null
    @Volatile private var lastLoadedApps: AllAppsList? = null
    @Volatile private var searchGeneration = 0L
    private var lastQuery: String? = null
    private var lastCallback: SearchCallback<BaseAllAppsAdapter.AdapterItem>? = null
    private var lastDeliveredItems: ArrayList<BaseAllAppsAdapter.AdapterItem>? = null

    private val appSearchProvider = AppSearchProvider
    private val shortcutSearchProvider = ShortcutSearchProvider
    private val historySearchProvider = HistorySearchProvider

    private val searchProviders: List<SearchProvider> = listOf(
        SettingsSearchProvider,
        FileSearchProvider,
        ContactsSearchProvider,
        WebSuggestionProvider,
    )

    override fun doSearch(query: String, callback: SearchCallback<BaseAllAppsAdapter.AdapterItem>) {
        app.lawnchair.search.PrimeSearchTrace.record("engine doSearch len=${query.length} same=${query == lastQuery} callbackChanged=${callback !== lastCallback} prime=$primeSearch")
        // IME visibility/focus changes can request the same drawer search again.
        // Keep the current provider flows and displayed results instead of
        // restarting network suggestions for an unchanged query.
        // Prime Search must be able to retry an identical query: the previous
        // snapshot may have been published before the app model was ready.
        if (!primeSearch && query == lastQuery && lastDeliveredItems != null) {
            val previous = lastDeliveredItems.orEmpty()
            val visible = PrivateSpaceSearchFilter(context).filterAdapterItems(previous)
            if (visible == previous) {
                if (callback !== lastCallback) {
                    lastCallback = callback
                    callback.onSearchResult(query, visible)
                }
                return
            }
            // Revalidate cached results if a profile changed while searching.
            callback.onSearchResult(query, visible)
        }
        lastQuery = query
        lastCallback = callback
        lastDeliveredItems = null
        val generation = ++searchGeneration
        modelRetryJob?.cancel()
        currentJob?.cancel()
        app.lawnchair.search.PrimeSearchTrace.record("engine awaitingModel len=${query.length} generation=$generation")
        val searchWithApps: (AllAppsList) -> Unit = searchWithApps@{ apps ->
            app.lawnchair.search.PrimeSearchTrace.record("engine modelReady len=${query.length} generation=$generation current=$searchGeneration apps=${apps.data.size}")
            if (generation != searchGeneration) return@searchWithApps
            // Querying published shortcuts can be expensive. Keep it off the
            // model/UI callback thread so typing remains responsive.
            currentJob?.cancel()
            currentJob = coroutineScope.launch {
                app.lawnchair.search.PrimeSearchTrace.record("engine jobStart len=${query.length} generation=$generation")
                val appSearchStarted = SystemClock.elapsedRealtime()
                val drawerTypoMatching = primeMatching &&
                    PrimeSearchResultPreferences.fuzzyApps(context, preferenceSurface)
                app.lawnchair.search.PrimeSearchTrace.record("engine matchStart len=${query.length} strict=$drawerTypoMatching")
                // Cap compact matching before target conversion and adapter binding.
                // Expanded Prime Search explicitly opts into the full result set.
                val appLimit = if (expandedAppResults) Int.MAX_VALUE else if (primeMatching) 48 else null
                val appResults = appSearchProvider.search(
                    context, query, apps, appLimit,
                    if (primeMatching) false else null,
                    strictTypos = drawerTypoMatching,
                )
                // Prime and drawer must agree on literal substring matches.
                // If the strict typo pass unexpectedly returns no applications,
                // retry with the normal contains-based matcher before publishing
                // an empty app section. This preserves typo tolerance when it
                // succeeds and never replaces its ranked matches.
                val resolvedAppResults = if (primeMatching && appResults.isEmpty() && query.isNotBlank()) {
                    appSearchProvider.search(
                        context, query, apps, appLimit, false,
                        strictTypos = false,
                    ).also { fallback ->
                        app.lawnchair.search.PrimeSearchTrace.record(
                            "engine appFallback len=${query.length} count=${fallback.size} prime=$primeSearch"
                        )
                    }
                } else appResults
                app.lawnchair.search.PrimeSearchTrace.record("engine appMatch len=${query.length} count=${resolvedAppResults.size} ms=${SystemClock.elapsedRealtime() - appSearchStarted}")
                if (primeSearch) app.lawnchair.search.PrimeSearchTrace.record(
                    "engine appDiagnostic queryLength=${query.length} modelApps=${apps.data.size} matches=${resolvedAppResults.size} strict=$drawerTypoMatching"
                )
                if (generation != searchGeneration) return@launch
                // Deliver apps independently of slower contacts, shortcuts, files
                // and network providers. A provider that stalls cannot hide apps.
                if (primeMatching && resolvedAppResults.isNotEmpty()) {
                    val appTargets = translateToSearchTargets(resolvedAppResults)
                    setFirstItemQuickLaunch(appTargets)
                    val appItems = drawerSectionItems(transformSearchResults(appTargets))
                    withContext(Dispatchers.Main) {
                        if (generation == searchGeneration) {
                            val snapshot = PrivateSpaceSearchFilter(context).filterAdapterItems(appItems)
                            lastDeliveredItems = ArrayList(snapshot)
                            lastCallback?.onSearchResult(query, ArrayList(snapshot))
                        }
                    }
                }
                // Publish application matches immediately. Shortcut discovery
                // can take much longer on devices with many installed apps.
                val shortcutResultsFlow = flow {
                    emit(emptyList<SearchResult.Shortcut>())
                    val shortcuts = if (primeMatching) {
                        shortcutSearchProvider.searchForPrime(context, query, apps.data, resolvedAppResults)
                    } else {
                        shortcutSearchProvider.search(context, resolvedAppResults)
                    }
                    emit(shortcuts)
                }.flowOn(Dispatchers.IO)

                // Each provider flow starts by emitting an empty list so that combine() can
                // produce a first value without waiting for the slowest provider (e.g. web
                // suggestions blocked on a network roundtrip, or contacts/files with no
                // timeout). App and shortcut matches are computed synchronously above, so this
                // lets them appear immediately and then be augmented as providers complete.
                // See issue #7325 (symptom 1: results gated behind the slowest provider).
                val nonAppProvidersFlow = combine(
                    searchProviders.map { provider ->
                        (if (primeMatching && provider === ContactsSearchProvider) {
                            if (primeSearch) ContactsSearchProvider.searchForPrime(context, query)
                            else ContactsSearchProvider.searchForDrawer(context, query)
                        } else if (primeMatching && provider === FileSearchProvider) {
                            FileSearchProvider.searchForPrime(context, query)
                        } else if (!primeSearch && provider === WebSuggestionProvider) {
                            WebSuggestionProvider.searchForDrawer(context, query)
                        } else provider.search(context, query)).onStart { emit(emptyList()) }
                    },
                ) { resultsArray ->
                    resultsArray.toList().flatten()
                }

                // Prime Search has its own calculator category switch. Do not
                // silently hide calculations because the legacy drawer toggle is off.
                val calculatorEnabled = app.lawnchair.prime.search.PrimeSearchResultPreferences.enabled(
                    context,
                    app.lawnchair.prime.search.PrimeSearchResultPreferences.Category.CALCULATOR,
                    preferenceSurface,
                )
                val calcResult = if (calculatorEnabled) {
                    CalculatorSearchProvider.search(
                        context, query, respectLegacyPreference = !primeSearch,
                    ).firstOrNull()
                } else null
                val actions = generateActionResults(query).filterNot { primeSearch && it is SearchResult.Action.SearchSettings }
                var previousProviderSnapshot: Pair<List<SearchResult>, List<SearchResult.Shortcut>>? = null
                combine(nonAppProvidersFlow, shortcutResultsFlow) { nonAppResults, shortcutResults ->
                    nonAppResults to shortcutResults
                }.collect { (nonAppResults, shortcutResults) ->
                    val providerSnapshot = nonAppResults to shortcutResults
                    if (previousProviderSnapshot == providerSnapshot) return@collect
                    previousProviderSnapshot = providerSnapshot
                    val updateStarted = SystemClock.elapsedRealtime()
                    val drawerWebActions = if (primeSearch) emptyList() else {
                        val settings = app.lawnchair.prime.search.PrimeSearchResultPreferences
                        val surface = preferenceSurface
                        if (settings.enabled(context, app.lawnchair.prime.search.PrimeSearchResultPreferences.Category.WEB_SHORTCUTS, surface)) {
                            settings.enabledWebEngines(context, surface).map { engine ->
                                SearchResult.Action.WebShortcut(
                                    query = query,
                                    providerName = engine.title,
                                    searchUrl = engine.url + android.net.Uri.encode(query),
                                    providerIconRes = R.drawable.ic_allapps_search,
                                    tintIcon = true,
                                )
                            }
                        } else emptyList()
                    }
                    val allResults = resolvedAppResults + shortcutResults + (calcResult ?: emptyList()) + nonAppResults + actions + drawerWebActions

                    val drawerEntries = if (primeSearch || query.isBlank()) emptyList() else {
                        val preferences = app.lawnchair.prime.search.PrimeSearchResultPreferences
                        val surface = preferenceSurface
                        val entries = mutableListOf<SearchResult.PrimeEntry>()
                        if (preferences.enabled(context, app.lawnchair.prime.search.PrimeSearchResultPreferences.Category.CALENDAR, surface)) {
                            runCatching { app.lawnchair.prime.search.PrimeCalendarSearch.events(context, query, surface) }
                                .getOrDefault(emptyList()).forEach {
                                    entries.add(SearchResult.PrimeEntry("Agenda", it.title, it.detail, it.uri))
                                }
                        }
                        if (preferences.enabled(context, app.lawnchair.prime.search.PrimeSearchResultPreferences.Category.REMINDERS, surface)) {
                            runCatching { app.lawnchair.prime.search.PrimeTasksSearch.search(context, query, surface) }
                                .getOrDefault(emptyList()).forEach {
                                    entries.add(SearchResult.PrimeEntry("Tâches", it.title, it.detail, it.uri))
                                }
                        }
                        if (preferences.enabled(context, app.lawnchair.prime.search.PrimeSearchResultPreferences.Category.NOTIFICATIONS, surface) &&
                            app.lawnchair.prime.search.PrimeNotificationHistory.isGranted(context)) {
                            runCatching { app.lawnchair.prime.search.PrimeNotificationHistory.searchForDrawer(context, query) }
                                .getOrDefault(emptyList()).forEach {
                                    entries.add(SearchResult.PrimeEntry("Notifications", it.app + " · " + it.title, it.body, null))
                                }
                        }
                        entries
                    }
                    val visibleResults = if (primeSearch) allResults else {
                        val prefs = app.lawnchair.prime.search.PrimeSearchResultPreferences
                        val surface = preferenceSurface
                        allResults.filter { result ->
                            val category = when (result) {
                                is SearchResult.App -> app.lawnchair.prime.search.PrimeSearchResultPreferences.Category.APPS
                                is SearchResult.Shortcut -> app.lawnchair.prime.search.PrimeSearchResultPreferences.Category.APP_SHORTCUTS
                                is SearchResult.File -> app.lawnchair.prime.search.PrimeSearchResultPreferences.Category.FILES
                                is SearchResult.Contact -> app.lawnchair.prime.search.PrimeSearchResultPreferences.Category.CONTACTS
                                is SearchResult.Setting -> app.lawnchair.prime.search.PrimeSearchResultPreferences.Category.SETTINGS
                                is SearchResult.History -> app.lawnchair.prime.search.PrimeSearchResultPreferences.Category.HISTORY
                                is SearchResult.Calculation -> app.lawnchair.prime.search.PrimeSearchResultPreferences.Category.CALCULATOR
                                is SearchResult.WebSuggestion -> app.lawnchair.prime.search.PrimeSearchResultPreferences.Category.WEB
                                is SearchResult.Action.WebShortcut -> app.lawnchair.prime.search.PrimeSearchResultPreferences.Category.WEB_SHORTCUTS
                                else -> null
                            }
                            category == null || prefs.enabled(context, category, surface)
                        }
                    }
                    val resultsForSurface = if (primeSearch) {
                        visibleResults + drawerEntries
                    } else {
                        val preferences = app.lawnchair.prime.search.PrimeSearchResultPreferences
                        val priorities = preferences.order(context, preferenceSurface)
                            .withIndex().associate { it.value to it.index }
                        fun categoryOf(result: SearchResult):
                            app.lawnchair.prime.search.PrimeSearchResultPreferences.Category? =
                            when (result) {
                                is SearchResult.App -> app.lawnchair.prime.search.PrimeSearchResultPreferences.Category.APPS
                                is SearchResult.Shortcut -> app.lawnchair.prime.search.PrimeSearchResultPreferences.Category.APP_SHORTCUTS
                                is SearchResult.File -> app.lawnchair.prime.search.PrimeSearchResultPreferences.Category.FILES
                                is SearchResult.Contact -> app.lawnchair.prime.search.PrimeSearchResultPreferences.Category.CONTACTS
                                is SearchResult.Setting -> app.lawnchair.prime.search.PrimeSearchResultPreferences.Category.SETTINGS
                                is SearchResult.History -> app.lawnchair.prime.search.PrimeSearchResultPreferences.Category.HISTORY
                                is SearchResult.Calculation -> app.lawnchair.prime.search.PrimeSearchResultPreferences.Category.CALCULATOR
                                is SearchResult.WebSuggestion -> app.lawnchair.prime.search.PrimeSearchResultPreferences.Category.WEB
                                is SearchResult.Action.WebShortcut -> app.lawnchair.prime.search.PrimeSearchResultPreferences.Category.WEB_SHORTCUTS
                                is SearchResult.PrimeEntry -> when (result.category) {
                                    "Agenda" -> app.lawnchair.prime.search.PrimeSearchResultPreferences.Category.CALENDAR
                                    "Tâches" -> app.lawnchair.prime.search.PrimeSearchResultPreferences.Category.REMINDERS
                                    "Notifications" -> app.lawnchair.prime.search.PrimeSearchResultPreferences.Category.NOTIFICATIONS
                                    else -> null
                                }
                                else -> null
                            }
                        (visibleResults + drawerEntries).withIndex()
                            .sortedWith(compareBy(
                                { indexed -> categoryOf(indexed.value)?.let { priorities[it] } ?: Int.MAX_VALUE },
                                { it.index },
                            ))
                            .map { it.value }
                    }
                    val searchTargets = translateToSearchTargets(resultsForSurface)
                    setFirstItemQuickLaunch(searchTargets)
                    val adapterItems = drawerSectionItems(transformSearchResults(searchTargets))
                    if (primeSearch) app.lawnchair.search.PrimeSearchTrace.record(
                        "engine targets total=${searchTargets.size} apps=${searchTargets.count { it.resultType == SearchTargetCompat.RESULT_TYPE_APPLICATION }} adapterItems=${adapterItems.size}"
                    )
                    app.lawnchair.search.PrimeSearchTrace.record("engine transform len=${query.length} items=${adapterItems.size} ms=${SystemClock.elapsedRealtime() - updateStarted}")
                    withContext(Dispatchers.Main) {
                        if (generation != searchGeneration) return@withContext
                        val snapshot = PrivateSpaceSearchFilter(context).filterAdapterItems(adapterItems)
                        lastDeliveredItems = ArrayList<BaseAllAppsAdapter.AdapterItem>(snapshot)
                        app.lawnchair.search.PrimeSearchTrace.record("engine deliver len=${query.length} items=${snapshot.size} generation=$generation")
                        lastCallback?.onSearchResult(query, ArrayList(snapshot))
                    }
                }
            }
        }
        // runWhenModelLoaded can stop invoking callbacks after its previous
        // registration is cancelled. Prime Search already received a loaded
        // app model for this overlay session, so reuse it for subsequent keystrokes.
        // This also avoids dropping a query while a new model callback is pending.
        val cachedApps = if (primeSearch) lastLoadedApps else null
        if (cachedApps != null) {
            app.lawnchair.search.PrimeSearchTrace.record("engine reuseModel len=${query.length} apps=${cachedApps.data.size}")
            searchWithApps(cachedApps)
        } else {
            modelRetryJob = appState.model.runWhenModelLoaded(coroutineScope) { apps ->
                if (generation == searchGeneration) {
                    if (primeSearch) lastLoadedApps = apps
                    searchWithApps(apps)
                }
            }
        }
    }

    override fun doZeroStateSearch(callback: SearchCallback<BaseAllAppsAdapter.AdapterItem>) {
        app.lawnchair.search.PrimeSearchTrace.record("engine zeroState prime=$primeSearch")
        lastQuery = null
        lastCallback = null
        lastDeliveredItems = null
        searchGeneration++
        modelRetryJob?.cancel()
        currentJob?.cancel()

        val prefs = PreferenceManager.getInstance(context)
        val historyEnabled = prefs.searchResulRecentSuggestion.get() &&
            app.lawnchair.prime.search.PrimeSearchResultPreferences.enabled(
                context,
                app.lawnchair.prime.search.PrimeSearchResultPreferences.Category.HISTORY,
                preferenceSurface,
            )

        if (!historyEnabled) {
            callback.clearSearchResult()
        } else {
            currentJob = coroutineScope.launch {
                val prefs2 = PreferenceManager2.getInstance(context)
                val maxHistory = prefs2.maxRecentResultCount.firstCached()

                val historyResults = historySearchProvider.getRecentKeywords(context, maxHistory)

                val resultsToTranslate = if (historyResults.isNotEmpty()) {
                    historyResults + listOf(SearchResult.Action.SearchSettings)
                } else {
                    listOf(
                        SearchResult.Action.EmptyState(
                            titleRes = R.string.search_empty_state_title,
                            subtitleRes = R.string.search_empty_state_no_history_subtitle,
                        ),
                        SearchResult.Action.SearchSettings,
                    )
                }

                val searchTargets = translateToSearchTargets(resultsToTranslate)
                val adapterItems = transformSearchResults(searchTargets)
                withContext(Dispatchers.Main) {
                    callback.onSearchResult("", PrivateSpaceSearchFilter(context).filterAdapterItems(adapterItems))
                }
            }
        }
    }

    override fun cancel(interruptActiveRequests: Boolean) {
        app.lawnchair.search.PrimeSearchTrace.record("engine cancel interrupt=$interruptActiveRequests previousLen=${lastQuery?.length ?: 0} prime=$primeSearch")
        lastQuery = null
        lastCallback = null
        searchGeneration++
        modelRetryJob?.cancel()
        currentJob?.cancel()
    }

    private fun generateActionResults(query: String): List<SearchResult.Action> {
        val actions = mutableListOf<SearchResult.Action>()
        val prefs = PreferenceManager.getInstance(context)
        val prefs2 = PreferenceManager2.getInstance(context)

        if (prefs.searchResultStartPageSuggestion.get()) {
            val provider = prefs2.webSuggestionProvider.firstCached()
            val webProvider = provider.configure(context)

            val providerName = if (webProvider is CustomWebSearchProvider) {
                webProvider.getDisplayName()
            } else {
                context.getString(webProvider.label)
            }

            actions.add(
                SearchResult.Action.WebSearch(
                    query = query,
                    providerName = providerName,
                    searchUrl = webProvider.getSearchUrl(query),
                    providerIconRes = webProvider.iconRes,
                    tintIcon = webProvider is CustomWebSearchProvider,
                ),
            )
        }

        if (SearchLinksTarget.resolveMarketSearchActivity(context) != null) {
            actions.add(SearchResult.Action.MarketSearch(query = query))
        }

        actions.add(SearchResult.Action.SearchSettings)

        return actions
    }

    private val sectionBuilders: List<SectionBuilder> = listOf(
        AppsAndShortcutsSectionBuilder,
        CalculationSectionBuilder,
        WebSuggestionsSectionBuilder,
        ContactsSectionBuilder,
        FilesSectionBuilder,
        PrimeEntriesSectionBuilder,
        SettingsSectionBuilder,
        HistorySectionBuilder,
        ActionsSectionBuilder,
        EmptyStateSectionBuilder,
        SearchSettingsSectionBuilder,
    )


    private fun drawerSectionItems(items: List<BaseAllAppsAdapter.AdapterItem>): List<BaseAllAppsAdapter.AdapterItem> {
        if (primeSearch || items.isEmpty()) return items
        val searchItems = items.mapNotNull { it as? app.lawnchair.search.adapter.SearchAdapterItem }
        if (searchItems.size != items.size) return items
        // Section builders emit their own fixed order. Apply the drawer's saved
        // category order after grouping so the visible cards match preferences.
        val priorities = PrimeSearchResultPreferences.order(context, PrimeSearchResultPreferences.Surface.DRAWER)
            .withIndex().associate { it.value to it.index }
        return app.lawnchair.search.DrawerSearchSectionAdapterItem.group(searchItems)
            .withIndex()
            .sortedWith(compareBy(
                { indexed ->
                    (indexed.value as? app.lawnchair.search.DrawerSearchSectionAdapterItem)
                        ?.category?.let { priorities[it] } ?: Int.MAX_VALUE
                },
                { it.index },
            ))
            .map { it.value }
    }

    private fun translateToSearchTargets(
        results: List<SearchResult>,
    ): List<SearchTargetCompat> {
        val factory = SearchTargetFactory(context)

        // The new function is just a flatMap. It's declarative and beautiful.
        val builders = if (primeSearch) {
            sectionBuilders.map { builder ->
                if (builder === AppsAndShortcutsSectionBuilder) PrimeAppsAndShortcutsSectionBuilder else builder
            }
        } else {
            PrimeSearchCategoryPresentation.orderedDrawerBuilders(context)
        }
        return builders.flatMap { builder ->
            builder.build(context, factory, results)
        }
    }
}
