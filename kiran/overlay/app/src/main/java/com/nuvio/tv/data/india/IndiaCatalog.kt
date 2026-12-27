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
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.ResponseBody
import org.json.JSONObject
import retrofit2.Retrofit
import retrofit2.http.GET
import retrofit2.http.Query

/** TMDB's list of streaming services available in a region, read raw so no extra models are needed. */
interface KiranTmdbProviderApi {
    @GET("watch/providers/movie")
    suspend fun movieProviders(
        @Query("api_key") apiKey: String,
        @Query("watch_region") region: String
    ): ResponseBody
}

/**
 * KiranChorati's built-in home rows: Hindi-language content, in English labels.
 *
 * Order: Hindi rows, Marathi, genre rows, then "Trending on <service>" rows at the very end.
 *
 * Exposed as a synthetic [Addon] (same approach as Nuvio's media-server catalogs), so every existing
 * home feature (hero, paging, focus, hiding rows) works on these rows unchanged.
 * Items use `tmdb:<id>` ids, which the details screen resolves to canonical ids for stream lookup.
 *
 * The service rows look up TMDB's own provider ids for India when the app starts and match them by name,
 * so a row can never be filed under the wrong service. A service TMDB doesn't list simply gets no row.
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
        val providers: String? = null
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

    // Genre rows (Hindi-language content), right after Marathi.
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

    /** "Trending on <service>" rows, only for services TMDB lists for India. */
    private fun serviceSpecs(): List<Spec> = services.flatMap { svc ->
        val ids = resolvedIds[svc.key] ?: return@flatMap emptyList<Spec>()
        listOf(
            Spec(
                "svc.${svc.key}.movies", "Trending on ${svc.label}: Movies",
                series = false, language = "hi", minVotes = 2, recentMonths = 24, providers = ids
            ),
            Spec(
                "svc.${svc.key}.series", "Trending on ${svc.label}: Shows",
                series = true, language = "hi", minVotes = 2, recentMonths = 36, providers = ids
            )
        )
    }

    private fun allSpecs(): List<Spec> = leadSpecs + genreSpecs + serviceSpecs()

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

    /** Empty (no rows) when no TMDB key was provided at build time. */
    val addons: Flow<List<Addon>> = flow {
        if (BuildConfig.TMDB_API_KEY.isBlank()) {
            emit(emptyList())
        } else {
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
        val key = BuildConfig.TMDB_API_KEY
        val page = skip / PAGE_SIZE + 1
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

        val contentType = if (spec.series) ContentType.SERIES else ContentType.MOVIE
        var items = body.results.orEmpty()
            .filter { !it.posterPath.isNullOrBlank() }
            .map { it.toPreview(contentType) }
        val totalPages = body.totalPages ?: page
        var hasMore = page < totalPages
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
            currentPage = page - 1,
            supportsSkip = true,
            skipStep = PAGE_SIZE,
            nextSkip = skip + PAGE_SIZE,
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
        private const val TOP_TEN = 10
        private const val LANGUAGE = "en-US"
        private const val IMG_BASE = "https://image.tmdb.org/t/p"
        private const val BASE_URL = "kiran-india://tmdb"
        private const val ADDON_ID = "kiran.india"

        fun isIndiaAddon(baseUrl: String?): Boolean = baseUrl?.startsWith(BASE_URL) == true
        fun isIndiaAddonId(addonId: String?): Boolean = addonId == ADDON_ID
    }
}
