package app.lawnchair.search.algorithms.engine.provider.apps

import android.content.Context
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.search.algorithms.PrivateSpaceSearchFilter
import app.lawnchair.search.algorithms.engine.SearchResult
import app.lawnchair.search.algorithms.filterHiddenApps
import com.android.launcher3.model.AllAppsList
import com.android.launcher3.model.PrimePinnedDrawerShortcuts
import com.android.launcher3.model.data.AppInfo
import com.android.launcher3.search.StringMatcherUtility
import java.text.Normalizer
import java.util.Locale

object AppSearchProvider {

    private val DIACRITICS_REMOVE_PATTERN = "\\p{M}+".toRegex()
    private val wordSeparator = Regex("[^\\p{L}\\p{N}]+")
    private data class PreparedName(val title: String, val normalized: String, val words: List<String>)
    private val preparedNames = java.util.WeakHashMap<AppInfo, PreparedName>()
    private fun prepared(app: AppInfo): PreparedName = synchronized(preparedNames) {
        val title = app.title.toString()
        preparedNames[app]?.takeIf { it.title == title } ?: run {
            val normalized = stripDiacritics(title).lowercase(Locale.getDefault())
            PreparedName(title, normalized, normalized.split(wordSeparator).filter { it.isNotEmpty() })
                .also { preparedNames[app] = it }
        }
    }

    /** Precompute the same matching keys used by live search, off the UI thread. */
    fun warmUp(allApps: AllAppsList) {
        allApps.data.forEach { prepared(it) }
    }

    fun search(context: Context, query: String, allApps: AllAppsList, maxResultsOverride: Int? = null, fuzzyOverride: Boolean? = null, strictTypos: Boolean = false): List<SearchResult.App> {
        val prefs = PreferenceManager2.getInstance(context)
        val hiddenApps = prefs.hiddenApps.firstCached()
        val hiddenAppsInSearch = prefs.hiddenAppsInSearch.firstCached()
        val maxAppResults = maxResultsOverride ?: prefs.maxAppSearchResultCount.firstCached()
        val enableFuzzySearch = fuzzyOverride ?: prefs.enableFuzzySearch.firstCached()

        val queryNormalized = stripDiacritics(query).lowercase(Locale.getDefault())
        // The model can publish a filtered app snapshot while Prime's native
        // pinned shortcuts live in its separate persistent drawer store.
        // Merge by component so entries remain searchable without duplicates.
        val privateSpace = PrivateSpaceSearchFilter(context)
        val stored = PrimePinnedDrawerShortcuts.getEntries(context).filter { privateSpace.allows(it.user) }
        val modelComponents = allApps.data.mapNotNull { it.componentName }.toHashSet()
        val searchableApps = (allApps.data + stored.filter { it.componentName !in modelComponents })
            .filterNot { app.lawnchair.prime.PrimeSelfAppVisibility.shouldHide(context, it) }
            .filter { privateSpace.allows(it.user) }

        val appResults = if (strictTypos) {
            strictTypoSearch(searchableApps, queryNormalized, maxAppResults, hiddenApps, hiddenAppsInSearch)
        } else if (enableFuzzySearch) {
            fuzzySearch(searchableApps, queryNormalized, maxAppResults, hiddenApps, hiddenAppsInSearch)
        } else {
            normalSearch(searchableApps, queryNormalized, maxAppResults, hiddenApps, hiddenAppsInSearch)
        }

        // Prime-owned drawer shortcuts are not installed launcher activities.
        // Include matching saved entries independently of the hidden-app filter,
        // which can hide the Prime package that hosts their synthetic components.
        val matches = stored.filter {
            stripDiacritics(it.title.toString()).lowercase(Locale.getDefault())
                .contains(queryNormalized)
        }
        val result = appResults.toMutableList()
        val seen = result.mapNotNull { it.componentName }.toHashSet()
        matches.forEach { app ->
            if (app.componentName?.let(seen::add) == true) result.add(app)
        }
        return result.map { SearchResult.App(data = it) }
    }

    // Shared relevance order for Prime Search and drawer search.
    // Beginning of title > beginning of another word > substring > typo.
    private fun relevance(app: AppInfo, query: String): Int {
        val name = prepared(app)
        return when {
            name.normalized.startsWith(query) -> 0
            name.words.any { it.startsWith(query) } -> 1
            name.normalized.contains(query) -> 2
            else -> 3
        }
    }

    private fun normalSearch(apps: List<AppInfo>, query: String, maxResultsCount: Int, hiddenApps: Set<String>, hiddenAppsInSearch: String): List<AppInfo> {
        // Do an intersection of the words in the query and each title, and filter out all the
        // apps that don't match all of the words in the query.
        val matcher = StringMatcherUtility.StringMatcher.getInstance()
        return apps.asSequence()
            .filter { prepared(it).normalized.contains(query) || StringMatcherUtility.matches(query, stripDiacritics(it.title.toString()), matcher) }
            .filterHiddenApps(query, hiddenApps, hiddenAppsInSearch)
            .sortedWith(compareBy<AppInfo> { relevance(it, query) }.thenBy { prepared(it).normalized })
            .take(maxResultsCount)
            .toList()
    }

    private fun fuzzySearch(apps: List<AppInfo>, query: String, maxResultsCount: Int, hiddenApps: Set<String>, hiddenAppsInSearch: String): List<AppInfo> {
        val filteredApps = apps.asSequence()
            .filterHiddenApps(query, hiddenApps, hiddenAppsInSearch)
            .toList()

        return filteredApps
            .mapNotNull { app ->
                val matchResult = AppMatcher.match(stripDiacritics(app.title.toString()), query)
                if (matchResult.type == MatchType.NO_MATCH && !prepared(app).normalized.contains(query)) null else Pair(app, matchResult)
            }
            .sortedWith(
                compareBy(
                    { relevance(it.first, query) },
                    { it.second.type.priority },
                    { -it.second.score },
                ),
            )
            .map { it.first }
            .take(maxResultsCount)
    }

    // Prime: accept small spelling mistakes without broad fuzzy similarity.
    // A typo must be close to a whole word in the application's display name.
    private fun strictTypoSearch(
        apps: List<AppInfo>,
        query: String,
        maxResults: Int,
        hiddenApps: Set<String>,
        hiddenAppsInSearch: String,
    ): List<AppInfo> {
        val needle = query.trim()
        if (needle.isEmpty()) return emptyList()
        val allowedEdits = when {
            needle.length < 4 -> 0
            needle.length < 7 -> 1
            else -> 2
        }
        return apps.asSequence()
            .filterHiddenApps(needle, hiddenApps, hiddenAppsInSearch)
            .mapNotNull { app ->
                val preparedName = prepared(app)
                val name = preparedName.normalized
                if (name.contains(needle)) {
                    // Exact substring wins, even in the middle of a word.
                    app to 0
                } else if (allowedEdits > 0) {
                    // Compare with substrings, not only entire words: "appp"
                    // should match the "app" in "App Lock".
                    val distance = preparedName.words.minOfOrNull { word ->
                        val lengths = ((needle.length - allowedEdits).coerceAtLeast(1))..(needle.length + allowedEdits)
                        lengths.minOfOrNull { length ->
                            if (length > word.length) allowedEdits + 1 else
                                (0..word.length - length).minOf { offset ->
                                    val segment = word.substring(offset, offset + length)
                                    if (!sharesEnoughCharacters(segment, needle, allowedEdits)) allowedEdits + 1
                                    else editDistanceWithin(segment, needle, allowedEdits)
                                }
                        } ?: (allowedEdits + 1)
                    } ?: (allowedEdits + 1)
                    if (distance <= allowedEdits) app to distance else null
                } else null
            }
            .sortedWith(compareBy<Pair<AppInfo, Int>> { relevance(it.first, needle) }
                .thenBy { it.second }
                .thenBy { prepared(it.first).normalized })
            .map { it.first }
            .take(maxResults)
            .toList()
    }

    // A distance of at most k implies at least max(lengths)-k shared characters
    // (counting duplicates). Cheap rejection before allocating the DP matrix.
    private fun sharesEnoughCharacters(word: String, needle: String, edits: Int): Boolean {
        val required = maxOf(word.length, needle.length) - edits * 2
        if (required <= 0) return true
        val counts = HashMap<Char, Int>()
        word.forEach { counts[it] = (counts[it] ?: 0) + 1 }
        var common = 0
        needle.forEach { c ->
            val count = counts[c] ?: 0
            if (count > 0) {
                common++
                counts[c] = count - 1
            }
        }
        return common >= required
    }

    // Bounded Damerau-Levenshtein: insertions, deletions, replacements
    // and adjacent letter transpositions count as one typo.
    private fun editDistanceWithin(a: String, b: String, limit: Int): Int {
        if (kotlin.math.abs(a.length - b.length) > limit) return limit + 1
        val rows = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) rows[i][0] = i
        for (j in 0..b.length) rows[0][j] = j
        for (i in 1..a.length) {
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                var distance = minOf(
                    rows[i - 1][j] + 1,
                    rows[i][j - 1] + 1,
                    rows[i - 1][j - 1] + cost,
                )
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                    distance = minOf(distance, rows[i - 2][j - 2] + 1)
                }
                rows[i][j] = distance
            }
        }
        return rows[a.length][b.length]
    }

    private fun stripDiacritics(input: String): String {
        return Normalizer.normalize(input, Normalizer.Form.NFKD)
            .replace(DIACRITICS_REMOVE_PATTERN, "")
    }
}
