package com.nuvio.tv.data.india

import com.nuvio.tv.BuildConfig
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbDiscoverResult
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.CatalogDescriptor
import com.nuvio.tv.domain.model.CatalogExtra
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.ResponseBody
import org.json.JSONObject
import retrofit2.Retrofit
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query

/** A few TMDB endpoints read as raw JSON, so no extra models are needed. */
interface KiranTmdbProviderApi {
    /** Streaming services available in a region. */
    @GET("watch/providers/movie")
    suspend fun movieProviders(
        @Query("api_key") apiKey: String,
        @Query("watch_region") region: String
    ): ResponseBody

    /** Every release TMDB knows of for a movie, per country, including the language of each release. */
    @GET("movie/{id}/release_dates")
    suspend fun movieReleaseDates(
        @Path("id") id: Int,
        @Query("api_key") apiKey: String
    ): ResponseBody
}

/**
 * KiranChorati's built-in home rows: Hindi-language content, plus titles that exist in Hindi, in English labels.
 *
 * Order: Hindi rows, Marathi, "in Hindi" rows (dubbed), genre rows, then "Trending on <service>" rows.
 *
 * Exposed as a synthetic [Addon] (same approach as Nuvio's media-server catalogs), so every existing
 * home feature (hero, paging, focus, hiding rows) works on these rows unchanged.
 * Items use `tmdb:<id>` ids, which the details screen resolves to canonical ids for stream lookup.
 *
 * TMDB has no "dubbed in Hindi" field. The "in Hindi" rows therefore keep only films for which TMDB lists a Hindi
 * release in India (that is real evidence of a Hindi version). Dubs made only for streaming are not recorded there;
 * those are caught by the all-language "Trending on <service>" rows, where the service decides which dubs exist.
 */
@Singleton
class IndiaCatalog @Inject constructor(
    private val tmdbApi: TmdbApi,
    @Named("tmdb") retrofit: Retrofit
) {
    private val providerApi: KiranTmdbProviderApi = retrofit.create(KiranTmdbProviderApi::class.java)

    private data class Spec(
        val id: String,
        val title: String,
        val series: Boolean,
        val language: String? = null,
        val country: String? = null,
        val sort: String = "popularity.desc",
        val minVotes: Int = 15,
        val recentMonths: Int? = null,
        val topTen: Boolean = false,
        val genres: String? = null,
        val maxDate: String? = null,
        val providers: String? = null,
        /** Keep only films that TMDB lists with a Hindi release in India. */
        val verifyHindi: Boolean = false
    )

    /** A streaming service shown as "Trending on <label>". [matches] is tested against TMDB's lower-cased name. */
    private class Service(val key: String, val label: String, val matches: (String) -> Boolean)

    // In the order they appear at the bottom of Home.
    private val services = listOf(
        Service("hotstar", "JioHotstar") { it.contains("hotstar") },
        Service("netflix", "Netflix") { it.startsWith("netflix") && !it.contains("kids") && !it.contains("channel") },
        Service("prime", "Prime Video") { it.contains("prime video") && !it.contains("channel") },
        Service("sonyliv", "SonyLIV") { it.replace(" ", "").contains("sonyliv") },
        Service("zee5", "ZEE5") { it.contains("zee5") }
    )

    // Hindi rows, then Marathi.
    private val leadSpecs = listOf(
        Spec("top10.movies", "Top 10 Movies in India Today", series = false, language = "hi", minVotes = 5, recentMonths = 8, topTen = true),
        Spec("top10.series", "Top 10 Shows in India Today", series = true, language = "hi", minVotes = 3, recentMonths = 14, topTen = true),
        Spec("trending.movies", "Trending in Hindi", series = false, language = "hi", minVotes = 10, recentMonths = 18),
        Spec("hindi.movies", "Bollywood Blockbusters", series = false, language = "hi", sort = "vote_count.desc", minVotes = 200),
        Spec("hindi.new", "New in Hindi", series = false, language = "hi", sort = "primary_release_date.desc", minVotes = 5, recentMonths = 6),
        Spec("hindi.series", "Hindi Series", series = true, language = "hi", minVotes = 8),
        Spec("hindi.web", "Latest Hindi Web Series", series = true, language = "hi", country = "IN", minVotes = 5, recentMonths = 30),
        Spec("hindi.classics", "Hindi Classics", series = false, language = "hi", sort = "vote_count.desc", minVotes = 50, maxDate = "1999-12-31"),
        Spec("marathi.movies", "Marathi Cinema", series = false, language = "mr", minVotes = 8)
    )

    // Films from other languages that also have a Hindi version (checked against TMDB's India releases).
    private val dubbedSpecs = listOf(
        Spec("dub.telugu", "Telugu Hits in Hindi", series = false, language = "te", sort = "vote_count.desc", minVotes = 50, verifyHindi = true),
        Spec("dub.tamil", "Tamil Hits in Hindi", series = false, language = "ta", sort = "vote_count.desc", minVotes = 50, verifyHindi = true),
        Spec("dub.malayalam", "Malayalam Hits in Hindi", series = false, language = "ml", sort = "vote_count.desc", minVotes = 30, verifyHindi = true),
        Spec("dub.kannada", "Kannada Hits in Hindi", series = false, language = "kn", sort = "vote_count.desc", minVotes = 30, verifyHindi = true),
        Spec("dub.hollywood", "Hollywood in Hindi", series = false, language = "en", minVotes = 500, recentMonths = 48, verifyHindi = true)
    )

    // Genre rows (Hindi-language content).
    private val genreSpecs = listOf(
        Spec("genre.action", "Action", series = false, language = "hi", genres = "28", minVotes = 30),
        Spec("genre.comedy", "Comedy", series = false, language = "hi", genres = "35", minVotes = 30),
        Spec("genre.thriller", "Thrillers", series = false, language = "hi", genres = "53", minVotes = 30),
        Spec("genre.horror", "Horror", series = false, language = "hi", genres = "27", minVotes = 15),
        Spec("genre.romance", "Romance", series = false, language = "hi", genres = "10749", minVotes = 30),
        Spec("genre.drama", "Drama", series = false, language = "hi", genres = "18", minVotes = 30),
        Spec("genre.crime", "Crime Dramas", series = true, language = "hi", genres = "80", minVotes = 5),
        Spec("genre.family", "Family", series = false, language = "hi", genres = "10751", minVotes = 15),
        Spec("genre.mystery", "Mystery", series = false, language = "hi", genres = "9648", minVotes = 15),
        Spec("genre.scifi", "Sci-Fi & Fantasy", series = false, language = "hi", genres = "878|14", minVotes = 10)
    )

    @Volatile
    private var resolvedIds: Map<String, String> = emptyMap()

    @Volatile
    private var resolveDone = false
    private val resolveLock = Mutex()

    /** movie id -> does TMDB list a Hindi release in India for it. Failures are never cached. */
    private val hindiReleaseCache = ConcurrentHashMap<Int, Boolean>()

    /**
     * "Trending on <service>" rows, only for services TMDB lists for India.
     * These are deliberately not limited by original language: whatever the service offers (including its
     * Hindi dubs of Telugu, Tamil, Malayalam, Kannada, Korean or Hollywood titles) can show up here.
     */
    private fun serviceSpecs(): List<Spec> = services.flatMap { svc ->
        val ids = resolvedIds[svc.key] ?: return@flatMap emptyList<Spec>()
        listOf(
            Spec(
                "svc.${svc.key}.movies", "Trending on ${svc.label}: Movies",
                series = false, minVotes = 20, recentMonths = 24, providers = ids
            ),
            Spec(
                "svc.${svc.key}.series", "Trending on ${svc.label}: Shows",
                series = true, minVotes = 10, recentMonths = 36, providers = ids
            )
        )
    }

    // ROWS_MODE is set by kiran/patch.py: "off" (no rows), "dubbed" (only the "in Hindi" rows) or "all".
    private fun allSpecs(): List<Spec> = when (ROWS_MODE) {
        "all" -> leadSpecs + dubbedSpecs + genreSpecs + serviceSpecs()
        "dubbed" -> dubbedSpecs
        else -> emptyList()
    }

    private suspend fun resolveProviders() {
        if (resolveDone) return
        resolveLock.withLock {
            if (resolveDone) return
            val body = providerApi.movieProviders(BuildConfig.TMDB_API_KEY, "IN").string()
            val results = JSONObject(body).optJSONArray("results") ?: return
            val ids = linkedMapOf<String, MutableList<Int>>()
            for (i in 0 until results.length()) {
                val item = results.optJSONObject(i) ?: continue
                val name = item.optString("provider_name")
                val id = item.optInt("provider_id", -1)
                if (id < 0 || name.isBlank()) continue
                val lower = name.lowercase(Locale.ROOT)
                for (svc in services) {
                    if (svc.matches(lower)) ids.getOrPut(svc.key) { mutableListOf() }.add(id)
                }
            }
            resolvedIds = ids.mapValues { entry -> entry.value.distinct().joinToString("|") }
            resolveDone = true
        }
    }

    private suspend fun hasHindiRelease(movieId: Int): Boolean {
        hindiReleaseCache[movieId]?.let { return it }
        val found: Boolean = try {
            val body = providerApi.movieReleaseDates(movieId, BuildConfig.TMDB_API_KEY).string()
            val results = JSONObject(body).optJSONArray("results")
            var hit = false
            if (results != null) {
                for (i in 0 until results.length()) {
                    val entry = results.optJSONObject(i) ?: continue
                    if (entry.optString("iso_3166_1") != "IN") continue
                    val releases = entry.optJSONArray("release_dates") ?: continue
                    for (j in 0 until releases.length()) {
                        if (releases.optJSONObject(j)?.optString("iso_639_1") == "hi") hit = true
                    }
                }
            }
            hit
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return false
        }
        hindiReleaseCache[movieId] = found
        return found
    }

    private suspend fun keepWithHindiRelease(items: List<MetaPreview>): List<MetaPreview> = coroutineScope {
        val gate = Semaphore(DUB_CHECK_PARALLEL)
        val flags = items.map { item ->
            async {
                val id = item.id.removePrefix("tmdb:").toIntOrNull()
                id != null && gate.withPermit { hasHindiRelease(id) }
            }
        }.awaitAll()
        items.filterIndexed { index, _ -> flags[index] }
    }

    /** Empty (no rows) when no TMDB key was provided at build time. */
    val addons: Flow<List<Addon>> = flow {
        if (BuildConfig.TMDB_API_KEY.isBlank()) {
            emit(emptyList())
        } else {
            if (ROWS_MODE == "all") {
                // Looking up the services must never hold Home back: give it a moment, then carry on.
                withTimeoutOrNull(2500L) {
                    try {
                        resolveProviders()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // offline or TMDB hiccup: Home simply has no service rows this time
                    }
                }
            }
            emit(listOf(buildAddon()))
        }
    }

    private fun buildAddon(): Addon = Addon(
        id = ADDON_ID,
        name = "India",
        version = "1.0.0",
        description = "India-focused catalogs",
        logo = null,
        baseUrl = BASE_URL,
        catalogs = allSpecs().map { spec ->
            CatalogDescriptor(
                type = if (spec.series) ContentType.SERIES else ContentType.MOVIE,
                id = spec.id,
                name = spec.title,
                extra = listOf(CatalogExtra(name = "skip")),
                showInHome = true,
                hasExplicitShowInHome = true
            )
        },
        types = listOf(ContentType.MOVIE, ContentType.SERIES),
        resources = emptyList()
    )

    /** One TMDB discover page for a row: its items and the total number of pages. */
    private suspend fun fetchPage(spec: Spec, page: Int, contentType: ContentType): Pair<List<MetaPreview>, Int> {
        val key = BuildConfig.TMDB_API_KEY
        val cutoff = spec.recentMonths?.let { monthsAgo(it) }
        val today = spec.maxDate ?: monthsAgo(0)
        val region = if (spec.providers != null) "IN" else null
        val monetization = if (spec.providers != null) "flatrate" else null

        val response = if (spec.series) {
            tmdbApi.discoverTv(
                apiKey = key,
                language = LANGUAGE,
                page = page,
                sortBy = spec.sort,
                voteCountGte = spec.minVotes,
                firstAirDateGte = cutoff,
                firstAirDateLte = today,
                withOriginalLanguage = spec.language,
                withOriginCountry = spec.country,
                withGenres = spec.genres,
                watchRegion = region,
                withWatchProviders = spec.providers,
                withWatchMonetizationTypes = monetization
            )
        } else {
            tmdbApi.discoverMovies(
                apiKey = key,
                language = LANGUAGE,
                page = page,
                sortBy = spec.sort,
                voteCountGte = spec.minVotes,
                releaseDateGte = cutoff,
                releaseDateLte = today,
                withOriginalLanguage = spec.language,
                withOriginCountry = spec.country,
                withGenres = spec.genres,
                watchRegion = region,
                withWatchProviders = spec.providers,
                withWatchMonetizationTypes = monetization
            )
        }
        val body = response.body()
        if (!response.isSuccessful || body == null) {
            throw IllegalStateException("TMDB request failed (${response.code()})")
        }
        val items = body.results.orEmpty()
            .filter { !it.posterPath.isNullOrBlank() }
            .map { it.toPreview(contentType) }
        return items to (body.totalPages ?: page)
    }

    suspend fun catalog(
        addonBaseUrl: String,
        addonId: String,
        addonName: String,
        catalogId: String,
        catalogName: String,
        type: String,
        skip: Int,
        extraArgs: Map<String, String>
    ): CatalogRow {
        val spec = allSpecs().firstOrNull { it.id == catalogId }
            ?: throw IllegalArgumentException("Unknown India catalog: $catalogId")
        val contentType = if (spec.series) ContentType.SERIES else ContentType.MOVIE
        val firstPage = skip / PAGE_SIZE + 1

        var items: List<MetaPreview>
        var totalPages = firstPage
        var lastPage = firstPage
        if (spec.verifyHindi && !spec.series) {
            // Most popular films are not dubbed, so look through up to a few pages to fill the row.
            val kept = mutableListOf<MetaPreview>()
            var fetched = 0
            while (true) {
                val (pageItems, total) = fetchPage(spec, lastPage, contentType)
                totalPages = total
                kept += keepWithHindiRelease(pageItems)
                fetched++
                if (kept.size >= DUB_MIN_ITEMS || lastPage >= totalPages || fetched >= DUB_MAX_PAGES) break
                lastPage++
            }
            items = kept
        } else {
            val (pageItems, total) = fetchPage(spec, firstPage, contentType)
            items = pageItems
            totalPages = total
        }

        var hasMore = lastPage < totalPages
        if (spec.topTen) {
            items = items.take(TOP_TEN)
            hasMore = false
        }

        return CatalogRow(
            addonId = addonId,
            addonName = addonName,
            addonBaseUrl = addonBaseUrl,
            catalogId = catalogId,
            catalogName = catalogName,
            type = contentType,
            rawType = type,
            items = items,
            isLoading = false,
            hasMore = hasMore,
            currentPage = lastPage - 1,
            supportsSkip = true,
            skipStep = PAGE_SIZE,
            nextSkip = lastPage * PAGE_SIZE,
            extraArgs = extraArgs
        )
    }

    private fun TmdbDiscoverResult.toPreview(type: ContentType): MetaPreview {
        val title = (title ?: name ?: originalTitle ?: originalName).orEmpty()
        val date = (releaseDate ?: firstAirDate).orEmpty()
        val poster = posterPath?.let { "$IMG_BASE/w342$it" }
        val backdrop = backdropPath?.let { "$IMG_BASE/w1280$it" }
        return MetaPreview(
            id = "tmdb:$id",
            type = type,
            rawType = if (type == ContentType.SERIES) "series" else "movie",
            name = title,
            poster = poster,
            posterShape = PosterShape.POSTER,
            background = backdrop,
            logo = null,
            description = overview?.takeIf { it.isNotBlank() },
            releaseInfo = date.take(4).takeIf { it.length == 4 },
            imdbRating = voteAverage?.takeIf { it > 0.0 }?.toFloat(),
            genres = emptyList(),
            landscapePoster = backdropPath?.let { "$IMG_BASE/w500$it" },
            voteCount = voteCount
        )
    }

    private fun monthsAgo(months: Int): String {
        val c = Calendar.getInstance()
        c.add(Calendar.MONTH, -months)
        return String.format(
            Locale.US, "%04d-%02d-%02d",
            c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH)
        )
    }

    companion object {
        const val PAGE_SIZE = 20
        private const val ROWS_MODE = "dubbed"
        private const val TOP_TEN = 10
        private const val DUB_MIN_ITEMS = 8
        private const val DUB_MAX_PAGES = 3
        private const val DUB_CHECK_PARALLEL = 6
        private const val LANGUAGE = "en-US"
        private const val IMG_BASE = "https://image.tmdb.org/t/p"
        private const val BASE_URL = "kiran-india://tmdb"
        private const val ADDON_ID = "kiran.india"

        fun isIndiaAddon(baseUrl: String?): Boolean = baseUrl?.startsWith(BASE_URL) == true
        fun isIndiaAddonId(addonId: String?): Boolean = addonId == ADDON_ID
    }
}
