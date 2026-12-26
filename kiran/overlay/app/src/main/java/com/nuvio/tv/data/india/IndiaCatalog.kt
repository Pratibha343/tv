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
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * KiranChorati's built-in home rows: Hindi-language content first, in English labels.
 *
 * Exposed as a synthetic [Addon] (same approach as Nuvio's media-server catalogs), so every existing
 * home feature (hero, paging, focus, hiding rows) works on these rows unchanged.
 * Items use `tmdb:<id>` ids, which the details screen resolves to canonical ids for stream lookup.
 */
@Singleton
class IndiaCatalog @Inject constructor(
    private val tmdbApi: TmdbApi
) {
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
        val maxDate: String? = null
    )

    // Hindi content first, then genre rows, then Marathi, Bengali and Punjabi.
    private val specs = listOf(
        Spec("top10.movies", "Top 10 Movies in India Today", series = false, language = "hi", minVotes = 5, recentMonths = 8, topTen = true),
        Spec("top10.series", "Top 10 Shows in India Today", series = true, language = "hi", minVotes = 3, recentMonths = 14, topTen = true),
        Spec("trending.movies", "Trending in Hindi", series = false, language = "hi", minVotes = 10, recentMonths = 18),
        Spec("hindi.movies", "Bollywood Blockbusters", series = false, language = "hi", sort = "vote_count.desc", minVotes = 200),
        Spec("hindi.new", "New in Hindi", series = false, language = "hi", sort = "primary_release_date.desc", minVotes = 5, recentMonths = 6),
        Spec("hindi.series", "Hindi Series", series = true, language = "hi", minVotes = 8),
        Spec("hindi.web", "Latest Hindi Web Series", series = true, language = "hi", country = "IN", minVotes = 5, recentMonths = 30),
        Spec("hindi.action", "Hindi Action", series = false, language = "hi", genres = "28", minVotes = 30),
        Spec("hindi.comedy", "Hindi Comedy", series = false, language = "hi", genres = "35", minVotes = 30),
        Spec("hindi.thriller", "Hindi Thrillers", series = false, language = "hi", genres = "53", minVotes = 30),
        Spec("hindi.romance", "Hindi Romance", series = false, language = "hi", genres = "10749", minVotes = 30),
        Spec("hindi.crime", "Hindi Crime Dramas", series = true, language = "hi", genres = "80", minVotes = 5),
        Spec("hindi.classics", "Hindi Classics", series = false, language = "hi", sort = "vote_count.desc", minVotes = 50, maxDate = "1999-12-31"),
        Spec("marathi.movies", "Marathi Cinema", series = false, language = "mr", minVotes = 8),
        Spec("bengali.movies", "Bengali Cinema", series = false, language = "bn", minVotes = 8),
        Spec("punjabi.movies", "Punjabi Cinema", series = false, language = "pa", minVotes = 8)
    )

    /** Empty (no rows) when no TMDB key was provided at build time. */
    val addons: Flow<List<Addon>> =
        flowOf(if (BuildConfig.TMDB_API_KEY.isBlank()) emptyList() else listOf(buildAddon()))

    private fun buildAddon(): Addon = Addon(
        id = ADDON_ID,
        name = "India",
        version = "1.0.0",
        description = "India-focused catalogs",
        logo = null,
        baseUrl = BASE_URL,
        catalogs = specs.map { spec ->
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
        val spec = specs.firstOrNull { it.id == catalogId }
            ?: throw IllegalArgumentException("Unknown India catalog: $catalogId")
        val key = BuildConfig.TMDB_API_KEY
        val page = skip / PAGE_SIZE + 1
        val cutoff = spec.recentMonths?.let { monthsAgo(it) }
        val today = spec.maxDate ?: monthsAgo(0)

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
                withGenres = spec.genres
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
                withGenres = spec.genres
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
