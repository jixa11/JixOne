/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.runtime.collectAsState
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.carousel.HorizontalMultiBrowseCarousel
import androidx.compose.material3.carousel.rememberCarouselState
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults.Indicator
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metrolist.music.LocalNavController
import androidx.navigation.compose.currentBackStackEntryAsState
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.AlbumItem
import com.metrolist.innertube.models.ArtistItem
import com.metrolist.innertube.models.EpisodeItem
import com.metrolist.innertube.models.PlaylistItem
import com.metrolist.innertube.models.PodcastItem
import com.metrolist.innertube.models.SongItem
import com.metrolist.innertube.models.WatchEndpoint
import com.metrolist.innertube.models.YTItem
import com.metrolist.innertube.utils.completed
import com.metrolist.innertube.utils.parseCookieString
import com.metrolist.music.LocalDatabase
import com.metrolist.music.LocalArtistNameAliases
import com.metrolist.music.LocalListenTogetherManager
import com.metrolist.music.LocalPlayerAwareWindowInsets
import com.metrolist.music.LocalPlayerConnection
import com.metrolist.music.R
import com.metrolist.music.constants.AutoRadioQueueKey
import com.metrolist.music.constants.GridItemSize
import com.metrolist.music.constants.GridItemsSizeKey
import com.metrolist.music.constants.GridThumbnailHeight
import com.metrolist.music.constants.InnerTubeCookieKey
import com.metrolist.music.constants.ListItemHeight
import com.metrolist.music.constants.ListThumbnailSize
import com.metrolist.music.constants.RandomizeHomeOrderKey
import com.metrolist.music.constants.SmallGridThumbnailHeight
import com.metrolist.music.constants.ThumbnailCornerRadius
import com.metrolist.music.db.entities.Album
import com.metrolist.music.db.entities.Artist
import com.metrolist.music.db.entities.LocalItem
import com.metrolist.music.db.entities.Playlist
import com.metrolist.music.db.entities.PlaylistEntity
import com.metrolist.music.db.entities.PlaylistSongMap
import com.metrolist.music.db.entities.Song
import com.metrolist.music.extensions.toMediaItem
import com.metrolist.music.models.toMediaMetadata
import com.metrolist.music.playback.queues.ListQueue
import com.metrolist.music.playback.queues.LocalAlbumRadio
import com.metrolist.music.playback.queues.YouTubeAlbumRadio
import com.metrolist.music.playback.queues.YouTubeQueue
import com.metrolist.music.ui.component.AlbumGridItem
import com.metrolist.music.ui.component.ArtistGridItem
import com.metrolist.music.ui.component.HideOnScrollFAB
import com.metrolist.music.ui.component.LocalBottomSheetPageState
import com.metrolist.music.ui.component.LocalMenuState
import com.metrolist.music.ui.component.NavigationTitle
import com.metrolist.music.ui.component.RandomizeGridItem
import com.metrolist.music.ui.component.SongGridItem
import com.metrolist.music.ui.component.SongListItem
import com.metrolist.music.ui.component.SpeedDialGridItem
import com.metrolist.music.ui.component.YouTubeGridItem
import com.metrolist.music.ui.jix.JixHeroCard
import com.metrolist.music.ui.jix.JixMediaCard
import com.metrolist.music.ui.jix.JixPlaylistCard
import com.metrolist.music.ui.jix.JixSectionHeader
import com.metrolist.music.ui.component.YouTubeListItem
import com.metrolist.music.ui.component.shimmer.GridItemPlaceHolder
import com.metrolist.music.ui.component.shimmer.ShimmerHost
import com.metrolist.music.ui.component.shimmer.TextPlaceholder
import com.metrolist.music.ui.menu.AlbumMenu
import com.metrolist.music.ui.menu.ArtistMenu
import com.metrolist.music.ui.menu.SongMenu
import com.metrolist.music.ui.menu.YouTubeAlbumMenu
import com.metrolist.music.ui.menu.YouTubeArtistMenu
import com.metrolist.music.ui.menu.YouTubePlaylistMenu
import com.metrolist.music.ui.menu.YouTubeSongMenu
import com.metrolist.music.ui.utils.resize
import com.metrolist.music.utils.joinByBullet
import com.metrolist.music.utils.joinToArtistString
import com.metrolist.music.utils.ArtistNameAliases
import com.metrolist.music.utils.makeTimeString
import com.metrolist.music.utils.rememberEnumPreference
import com.metrolist.music.utils.rememberPreference
import com.metrolist.music.viewmodels.HomeViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.random.Random

sealed class HomeSection(
    val id: String,
    val baseWeight: Int,
) {
    // JixOne 6: Explore is fully personalized — the onboarding picks ARE the
    // feed. The generic YouTube home sections are gone for good.

    /** The artists picked in the first-run onboarding, in selection order. */
    data object YourArtists : HomeSection("your_artists", 120)

    /** A plain shelf of items under one title (new releases, trending, podcasts). */
    data class Shelf(
        val key: String,
        val titleRes: Int,
    ) : HomeSection("shelf_$key", 60)

    /** One-tap playlists: a mix per favourite genre and a radio per picked artist. */
    data object ForYouPlaylists : HomeSection("for_you_playlists", 118)

    /** One content shelf per picked artist. */
    data class FromYourArtist(
        val index: Int,
    ) : HomeSection("from_your_artist_$index", 115 - index)

    /** "Fans might also like" artists gathered from the picked artists' pages. */
    data object SimilarArtists : HomeSection("similar_artists", 108)

    data object MoodAndGenres : HomeSection("mood_and_genres", 5)
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun HomeScreen(
    snackbarHostState: SnackbarHostState,
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val navController = LocalNavController.current
    val menuState = LocalMenuState.current
    val bottomSheetPageState = LocalBottomSheetPageState.current
    val database = LocalDatabase.current
    val playerConnection = LocalPlayerConnection.current ?: return
    val haptic = LocalHapticFeedback.current
    val listenTogetherManager = LocalListenTogetherManager.current
    val isListenTogetherGuest = listenTogetherManager?.let { it.isInRoom && !it.isHost } ?: false

    val isPlaying by playerConnection.isEffectivelyPlaying.collectAsStateWithLifecycle()
    val mediaMetadata by playerConnection.mediaMetadata.collectAsStateWithLifecycle()

    val explorePage by viewModel.explorePage.collectAsStateWithLifecycle()
    val onboardingArtists by viewModel.onboardingArtists.collectAsStateWithLifecycle()
    val onboardingRecommendations by viewModel.onboardingRecommendations.collectAsStateWithLifecycle()
    val onboardingSimilarArtists by viewModel.onboardingSimilarArtists.collectAsStateWithLifecycle()

    val allYtItems by viewModel.allYtItems.collectAsStateWithLifecycle()
    val artistNewReleases by viewModel.artistNewReleases.collectAsStateWithLifecycle()
    val artistRadios by viewModel.artistRadios.collectAsStateWithLifecycle()
    val trendingItems by viewModel.trendingItems.collectAsStateWithLifecycle()
    val podcastItems by viewModel.podcastItems.collectAsStateWithLifecycle()

    val isLoading: Boolean by viewModel.isLoading.collectAsStateWithLifecycle()
    val isMoodAndGenresLoading = isLoading && explorePage?.moodAndGenres == null
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    val pullRefreshState = rememberPullToRefreshState()


    val accountName by viewModel.accountName.collectAsStateWithLifecycle()
    val accountImageUrl by viewModel.accountImageUrl.collectAsStateWithLifecycle()
    val innerTubeCookie by rememberPreference(InnerTubeCookieKey, "")
    val autoRadioQueue by rememberPreference(AutoRadioQueueKey, defaultValue = true)

    LaunchedEffect(Unit) { viewModel.loadHomeData() }

    val shouldShowWrappedCard by viewModel.showWrappedCard.collectAsStateWithLifecycle()
    val wrappedState by viewModel.wrappedManager.state.collectAsStateWithLifecycle()
    val isWrappedDataReady = wrappedState.isDataReady

    val isLoggedIn =
        remember(innerTubeCookie) {
            "SAPISID" in parseCookieString(innerTubeCookie)
        }
    val url = if (isLoggedIn) accountImageUrl else null

    val scope = rememberCoroutineScope()
    // Track randomization job
    var randomizeJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    val lazylistState = rememberLazyListState()
    val gridItemSize by rememberEnumPreference(GridItemsSizeKey, GridItemSize.BIG)
    val currentGridHeight = if (gridItemSize == GridItemSize.BIG) GridThumbnailHeight else SmallGridThumbnailHeight
    val backStackEntry by navController.currentBackStackEntryAsState()
    val scrollToTop =
        backStackEntry?.savedStateHandle?.getStateFlow("scrollToTop", false)?.collectAsStateWithLifecycle()

    val wrappedDismissed by backStackEntry
        ?.savedStateHandle
        ?.getStateFlow("wrapped_seen", false)
        ?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(false) }


    val foundInSettings = stringResource(R.string.found_in_settings_content)
    LaunchedEffect(wrappedDismissed) {
        if (wrappedDismissed) {
            viewModel.markWrappedAsSeen()
            scope.launch {
                snackbarHostState.showSnackbar(foundInSettings)
            }
            backStackEntry?.savedStateHandle?.set("wrapped_seen", false) // Reset the value
        }
    }

    LaunchedEffect(scrollToTop?.value) {
        if (scrollToTop?.value == true) {
            lazylistState.animateScrollToItem(0)
            backStackEntry?.savedStateHandle?.set("scrollToTop", false)
        }
    }


    val ytGridItem: @Composable (YTItem) -> Unit = { item ->
        JixMediaCard(
            item = item,
            isActive = item.id in listOf(mediaMetadata?.album?.id, mediaMetadata?.id),
            isPlaying = isPlaying,
            modifier =
                Modifier
                    .combinedClickable(
                        onClick = {
                            when (item) {
                                is SongItem -> {
                                    if (!isListenTogetherGuest) {
                                        playerConnection.playQueue(
                                            if (autoRadioQueue) {
                                                YouTubeQueue(
                                                    item.endpoint ?: WatchEndpoint(
                                                        videoId = item.id,
                                                    ),
                                                    item.toMediaMetadata(),
                                                )
                                            } else {
                                                ListQueue(
                                                    title = item.title,
                                                    items = listOf(item.toMediaItem())
                                                )
                                            }
                                        )
                                    }
                                }

                                is AlbumItem -> {
                                    navController.navigate("album/${item.id}")
                                }

                                is ArtistItem -> {
                                    navController.navigate("artist/${item.id}")
                                }

                                is PlaylistItem -> {
                                    navController.navigate("online_playlist/${item.id}")
                                }

                                is PodcastItem -> {
                                    navController.navigate("online_podcast/${item.id}")
                                }

                                is EpisodeItem -> {
                                    if (!isListenTogetherGuest) {
                                        playerConnection.playQueue(
                                            ListQueue(
                                                title = item.title,
                                                items = listOf(item.toMediaMetadata().toMediaItem()),
                                            ),
                                        )
                                    }
                                }
                            }
                        },
                        onLongClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            menuState.show {
                                when (item) {
                                    is SongItem -> {
                                        YouTubeSongMenu(
                                            song = item,
                                            onDismiss = menuState::dismiss,
                                        )
                                    }

                                    is AlbumItem -> {
                                        YouTubeAlbumMenu(
                                            albumItem = item,
                                            onDismiss = menuState::dismiss,
                                        )
                                    }

                                    is ArtistItem -> {
                                        YouTubeArtistMenu(
                                            artist = item,
                                            onDismiss = menuState::dismiss,
                                        )
                                    }

                                    is PlaylistItem -> {
                                        YouTubePlaylistMenu(
                                            playlist = item,
                                            coroutineScope = scope,
                                            onDismiss = menuState::dismiss,
                                        )
                                    }

                                    is PodcastItem -> {
                                        YouTubePlaylistMenu(
                                            playlist = item.asPlaylistItem(),
                                            coroutineScope = scope,
                                            onDismiss = menuState::dismiss,
                                        )
                                    }

                                    is EpisodeItem -> {
                                        YouTubeSongMenu(
                                            song = item.asSongItem(),
                                            onDismiss = menuState::dismiss,
                                        )
                                    }
                                }
                            }
                        },
                    ),
        )
    }

    val heroSongs = remember(allYtItems) { allYtItems.filterIsInstance<SongItem>() }
    val heroArtistNames =
        remember(onboardingArtists) {
            onboardingArtists.orEmpty().takeLast(3).reversed().joinToString(" • ") { it.artist.name }
        }
    val greetingRes =
        remember {
            when (java.time.LocalTime.now().hour) {
                in 5..11 -> R.string.jix_greeting_morning
                in 12..17 -> R.string.jix_greeting_afternoon
                else -> R.string.jix_greeting_evening
            }
        }

    // JixOne 6: Explore shows the onboarding picks — their shelves and
    // similar artists — plus the Mood & Genres grid for manual browsing.
    // The generic YouTube home feed is gone for good.
    val homeSections =
        remember(
            onboardingArtists,
            onboardingRecommendations,
            onboardingSimilarArtists,
            explorePage?.moodAndGenres,
            explorePage?.newReleaseAlbums,
            artistNewReleases,
            artistRadios,
            trendingItems,
            podcastItems,
        ) {
            val list = mutableListOf<HomeSection>()
            if (!onboardingArtists.isNullOrEmpty()) list.add(HomeSection.YourArtists)
            if (artistNewReleases.isNotEmpty()) list.add(HomeSection.Shelf("new_from_artists", R.string.jix_new_from_your_artists))
            if (!onboardingRecommendations.isNullOrEmpty() || artistRadios.isNotEmpty()) list.add(HomeSection.ForYouPlaylists)
            onboardingRecommendations?.indices?.forEach { list.add(HomeSection.FromYourArtist(it)) }
            if (!onboardingSimilarArtists.isNullOrEmpty()) list.add(HomeSection.SimilarArtists)
            if (trendingItems.isNotEmpty()) list.add(HomeSection.Shelf("trending", R.string.jix_trending_now))
            if (!explorePage?.newReleaseAlbums.isNullOrEmpty()) list.add(HomeSection.Shelf("new_releases", R.string.new_release_albums))
            if (podcastItems.isNotEmpty()) list.add(HomeSection.Shelf("podcasts", R.string.filter_podcasts))
            if (explorePage?.moodAndGenres != null) list.add(HomeSection.MoodAndGenres)
            list
        }


    PullToRefreshBox(
        state = pullRefreshState,
        isRefreshing = isRefreshing,
        onRefresh = viewModel::refresh,
        indicator = {
            Indicator(
                isRefreshing = isRefreshing,
                state = pullRefreshState,
                modifier =
                    Modifier
                        .align(Alignment.TopCenter)
                        .padding(LocalPlayerAwareWindowInsets.current.asPaddingValues()),
            )
        },
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopStart,
        ) {
            val horizontalLazyGridItemWidthFactor = if (maxWidth * 0.475f >= 320.dp) 0.475f else 0.9f
            val horizontalLazyGridItemWidth = maxWidth * horizontalLazyGridItemWidthFactor
            LazyColumn(
                state = lazylistState,
                contentPadding = LocalPlayerAwareWindowInsets.current.asPaddingValues(),
            ) {
                item(key = "jixone_header") {
                    // Greeting header: time-of-day line in the accent color,
                    // the listener's name (or the page title) in heavy type.
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 4.dp),
                    ) {
                        Text(
                            text = stringResource(greetingRes).uppercase(),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.4.sp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = if (isLoggedIn && accountName.isNotBlank() && accountName != "Guest") {
                                accountName
                            } else {
                                stringResource(R.string.explore)
                            },
                            style = TextStyle(
                                fontSize = 34.sp,
                                fontWeight = FontWeight.Black,
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                // JixOne: while the no-filter connection is being set up (or
                // failed), say so — otherwise an empty Explore looks broken.
                item(key = "unblock_banner") {
                    val unblock by com.metrolist.music.unblock.Unblocker.state.collectAsState()
                    val busy = unblock is com.metrolist.music.unblock.Unblocker.State.Searching ||
                        unblock is com.metrolist.music.unblock.Unblocker.State.Checking
                    val failed = unblock is com.metrolist.music.unblock.Unblocker.State.Failed
                    AnimatedVisibility(visible = busy || failed) {
                        Text(
                            text = if (failed) stringResource(R.string.jix_unblock_failed_banner) else stringResource(R.string.jix_unblock_banner),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 6.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(MaterialTheme.colorScheme.secondaryContainer)
                                    .clickable { navController.navigate("settings/unblock") }
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                        )
                    }
                }
                // Hero: one tap starts a radio seeded from the listener's picks.
                if (heroSongs.isNotEmpty()) {
                    item(key = "jixone_hero") {
                        JixHeroCard(
                            eyebrow = stringResource(R.string.from_your_picks),
                            title = stringResource(R.string.jix_hero_title),
                            subtitle = heroArtistNames,
                            artistImages = onboardingArtists.orEmpty().takeLast(4).map { it.artist.thumbnailUrl },
                            onPlay = {
                                if (!isListenTogetherGuest) {
                                    playerConnection.playQueue(
                                        YouTubeQueue.radio(heroSongs.random().toMediaMetadata()),
                                    )
                                }
                            },
                        )
                    }
                }
                // JixOne 6: no artists picked yet? Explore leads with the
                // artist picker card instead of a generic feed.
                if (onboardingArtists?.isEmpty() == true && !isLoading) {
                    item(key = "pick_artists_cta") {
                        PickYourArtistsCard(
                            onPick = { navController.navigate("onboarding") },
                        )
                    }
                }

                item(key = "wrapped_card") {
                    AnimatedVisibility(visible = shouldShowWrappedCard) {
                        Card(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                            colors =
                                CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                ),
                        ) {
                            Box(
                                modifier =
                                    Modifier
                                        .fillMaxWidth(),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (isWrappedDataReady) {
                                    val bbhFont =
                                        try {
                                            FontFamily(Font(R.font.bbh_bartle_regular))
                                        } catch (e: Exception) {
                                            FontFamily.Default
                                        }
                                    Column(
                                        modifier = Modifier.padding(16.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                                    ) {
                                        Text(
                                            text = stringResource(R.string.wrapped_ready_title),
                                            style =
                                                MaterialTheme.typography.headlineLarge.copy(
                                                    fontFamily = bbhFont,
                                                    textAlign = TextAlign.Center,
                                                ),
                                        )
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Text(
                                            text = stringResource(R.string.wrapped_ready_subtitle),
                                            style =
                                                MaterialTheme.typography.bodyLarge.copy(
                                                    textAlign = TextAlign.Center,
                                                ),
                                        )
                                        Spacer(modifier = Modifier.height(16.dp))
                                        Button(onClick = {
                                            navController.navigate("wrapped")
                                        }) {
                                            Text(stringResource(R.string.open))
                                        }
                                    }
                                } else {
                                    com.metrolist.music.ui.jix.JixLoader()
                                }
                            }
                        }
                    }
                }
                homeSections.forEach { section ->
                    when (section) {
                        is HomeSection.YourArtists -> {
                            val artists = onboardingArtists
                            if (!artists.isNullOrEmpty()) {
                                item(key = "your_artists_title") {
                                    JixSectionHeader(
                                        title = stringResource(R.string.your_artists),
                                        onClick = { navController.navigate("onboarding") },
                                    )
                                }
                                item(key = "your_artists_list") {
                                    LazyRow(
                                        contentPadding =
                                            WindowInsets.systemBars
                                                .only(WindowInsetsSides.Horizontal)
                                                .asPaddingValues(),
                                    ) {
                                        items(artists, key = { "your_artist_${it.id}" }) { artist ->
                                            ytGridItem(
                                                ArtistItem(
                                                    id = artist.id,
                                                    title = artist.title,
                                                    thumbnail = artist.thumbnailUrl,
                                                    shuffleEndpoint = null,
                                                    radioEndpoint = null,
                                                ),
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        is HomeSection.Shelf -> {
                            val shelfItems: List<YTItem> =
                                when (section.key) {
                                    "new_from_artists" -> artistNewReleases
                                    "trending" -> trendingItems
                                    "new_releases" -> explorePage?.newReleaseAlbums.orEmpty()
                                    else -> podcastItems
                                }
                            if (shelfItems.isNotEmpty()) {
                                item(key = "shelf_title_${section.key}") {
                                    JixSectionHeader(
                                        title = stringResource(section.titleRes),
                                        onClick =
                                            when (section.key) {
                                                "trending" -> ({ navController.navigate("charts_screen") })
                                                "new_releases" -> ({ navController.navigate("new_release") })
                                                else -> null
                                            },
                                    )
                                }
                                item(key = "shelf_list_${section.key}") {
                                    LazyRow(
                                        contentPadding = PaddingValues(horizontal = 10.dp),
                                    ) {
                                        items(shelfItems, key = { "shelf_${section.key}_${it.id}" }) { item ->
                                            ytGridItem(item)
                                        }
                                    }
                                }
                            }
                        }

                        HomeSection.ForYouPlaylists -> {
                            item(key = "for_you_playlists_title") {
                                JixSectionHeader(
                                    eyebrow = stringResource(R.string.jix_one_tap),
                                    title = stringResource(R.string.jix_playlists_for_you),
                                )
                            }
                            item(key = "for_you_playlists_list") {
                                LazyRow(contentPadding = PaddingValues(horizontal = 10.dp)) {
                                    items(
                                        onboardingRecommendations.orEmpty().filter { shelf -> shelf.items.any { it is SongItem } },
                                        key = { "genre_mix_${it.genre}" },
                                    ) { shelf ->
                                        val songs = shelf.items.filterIsInstance<SongItem>()
                                        val title = stringResource(R.string.jix_genre_mix, stringResource(jixGenreName(shelf.genre)))
                                        JixPlaylistCard(
                                            title = title,
                                            subtitle = shelf.artists.take(3).joinToString(" • ") { it.artist.name },
                                            images = songs.map { it.thumbnail },
                                            onPlay = {
                                                if (!isListenTogetherGuest) {
                                                    playerConnection.playQueue(
                                                        ListQueue(title = title, items = songs.shuffled().map { it.toMediaItem() }),
                                                    )
                                                }
                                            },
                                        )
                                    }
                                    items(artistRadios, key = { "artist_radio_${it.id}" }) { artist ->
                                        JixPlaylistCard(
                                            title = stringResource(R.string.jix_artist_radio, artist.title),
                                            subtitle = stringResource(R.string.jix_artist_radio_desc),
                                            images = listOf(artist.thumbnail),
                                            onPlay = {
                                                if (!isListenTogetherGuest) {
                                                    (artist.radioEndpoint ?: artist.shuffleEndpoint)?.let {
                                                        playerConnection.playQueue(YouTubeQueue(it))
                                                    }
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }

                        is HomeSection.FromYourArtist -> {
                            val recommendation = onboardingRecommendations?.getOrNull(section.index)
                            recommendation?.let {
                                item(key = "from_your_artist_title_${section.index}") {
                                    JixSectionHeader(
                                        eyebrow = recommendation.artists.take(3).joinToString(" • ") { it.artist.name },
                                        title = stringResource(jixGenreName(recommendation.genre)),
                                    )
                                }
                                item(key = "from_your_artist_list_${section.index}") {
                                    LazyRow(
                                        contentPadding =
                                            WindowInsets.systemBars
                                                .only(WindowInsetsSides.Horizontal)
                                                .asPaddingValues(),
                                    ) {
                                        items(recommendation.items.distinctBy { it.id }, key = { "from_your_${section.index}_${it.id}" }) { item ->
                                            ytGridItem(item)
                                        }
                                    }
                                }
                            }
                        }

                        is HomeSection.SimilarArtists -> {
                            val similar = onboardingSimilarArtists
                            if (!similar.isNullOrEmpty()) {
                                item(key = "similar_artists_title") {
                                    JixSectionHeader(
                                        title = stringResource(R.string.similar_to_your_picks),
                                    )
                                }
                                item(key = "similar_artists_list") {
                                    LazyRow(
                                        contentPadding =
                                            WindowInsets.systemBars
                                                .only(WindowInsetsSides.Horizontal)
                                                .asPaddingValues(),
                                    ) {
                                        items(similar, key = { "similar_artist_${it.id}" }) { artist ->
                                            ytGridItem(artist)
                                        }
                                    }
                                }
                            }
                        }

                        HomeSection.MoodAndGenres -> {
                            explorePage?.moodAndGenres?.let { moodAndGenres ->
                                item(key = "mood_and_genres_title") {
                                    JixSectionHeader(
                                        title = stringResource(R.string.mood_and_genres),
                                        onClick = {
                                            navController.navigate("mood_and_genres")
                                        },
                                    )
                                }
                                item(key = "mood_and_genres_list") {
                                    LazyHorizontalGrid(
                                        rows = GridCells.Fixed(4),
                                        contentPadding = PaddingValues(6.dp),
                                        modifier =
                                            Modifier
                                                .height((MoodAndGenresButtonHeight + 12.dp) * 4 + 12.dp),
                                    ) {
                                        items(moodAndGenres.distinctBy { "${it.title}_${it.endpoint.browseId}_${it.endpoint.params}" }, key = { "${it.title}_${it.endpoint.browseId}_${it.endpoint.params}" }) {
                                            MoodAndGenresButton(
                                                title = it.title,
                                                onClick = {
                                                    navController.navigate(
                                                        "youtube_browse/${it.endpoint.browseId}?params=${it.endpoint.params}",
                                                    )
                                                },
                                                modifier =
                                                    Modifier
                                                        .padding(6.dp)
                                                        .width(180.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // JixOne 6: placeholders while the personalized shelves load.
                if (!onboardingArtists.isNullOrEmpty() && onboardingRecommendations == null) {
                    item(key = "shelves_shimmer") {
                        ShimmerHost {
                            repeat(2) {
                                TextPlaceholder(
                                    height = 36.dp,
                                    modifier =
                                        Modifier
                                            .padding(12.dp)
                                            .width(250.dp),
                                )
                                LazyRow(
                                    contentPadding =
                                        WindowInsets.systemBars
                                            .only(WindowInsetsSides.Horizontal)
                                            .asPaddingValues(),
                                ) {
                                    items(4) {
                                        GridItemPlaceHolder()
                                    }
                                }
                            }
                        }
                    }
                }

                if (isMoodAndGenresLoading) {
                    item(key = "mood_and_genres_shimmer") {
                        ShimmerHost {
                            TextPlaceholder(
                                height = 36.dp,
                                modifier =
                                    Modifier
                                        .padding(12.dp)
                                        .width(250.dp),
                            )
                            repeat(4) {
                                Row {
                                    repeat(2) {
                                        TextPlaceholder(
                                            height = MoodAndGenresButtonHeight,
                                            shape = RoundedCornerShape(16.dp),
                                            modifier =
                                                Modifier
                                                    .padding(horizontal = 12.dp)
                                                    .width(200.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            HideOnScrollFAB(
                visible = allYtItems.isNotEmpty(),
                lazyListState = lazylistState,
                icon = R.drawable.shuffle,
                onClick = {
                    if (!isListenTogetherGuest) {
                        scope.launch(Dispatchers.Main) {
                            when (val luckyItem = allYtItems.random()) {
                                is SongItem -> {
                                    playerConnection.playQueue(YouTubeQueue.radio(luckyItem.toMediaMetadata()))
                                }

                                is AlbumItem -> {
                                    playerConnection.playQueue(YouTubeAlbumRadio(luckyItem.playlistId))
                                }

                                is ArtistItem -> {
                                    luckyItem.radioEndpoint?.let {
                                        playerConnection.playQueue(YouTubeQueue(it))
                                    }
                                }

                                is PlaylistItem -> {
                                    luckyItem.playEndpoint?.let {
                                        playerConnection.playQueue(YouTubeQueue(it))
                                    }
                                }

                                else -> {}
                            }
                        }
                    }
                },
                onRecognitionClick = {
                    navController.navigate("recognition")
                },
            )
        }
    }
}

@Composable
private fun PickYourArtistsCard(
    onPick: () -> Unit,
) {
    // Stacked, not side by side: with a large system font the old row left
    // the text a sliver of width and it wrapped one word per line.
    val accent = com.metrolist.music.ui.jix.LocalJixAccent.current
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(accent.brush)
                .padding(20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier =
                    Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(accent.ink.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.jix_users),
                    contentDescription = null,
                    tint = accent.ink,
                    modifier = Modifier.size(26.dp),
                )
            }
            Spacer(Modifier.width(14.dp))
            Text(
                text = stringResource(R.string.explore_pick_artists_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Black,
                color = accent.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.explore_pick_artists_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = accent.ink.copy(alpha = 0.86f),
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(16.dp))
        Box(
            contentAlignment = Alignment.Center,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (accent.ink == Color.White) Color.White else Color.Black)
                    .clickable(onClick = onPick),
        ) {
            Text(
                text = stringResource(R.string.explore_pick_artists_button),
                fontWeight = FontWeight.ExtraBold,
                color = if (accent.ink == Color.White) accent.start else Color.White,
                maxLines = 1,
            )
        }
    }
}

/** Display name of an onboarding genre slug. */
private fun jixGenreName(genre: String): Int =
    when (genre) {
        "persian_pop" -> R.string.jix_genre_persian_pop
        "persian_classic" -> R.string.jix_genre_persian_classic
        "persian_rap" -> R.string.jix_genre_persian_rap
        "persian_rock" -> R.string.jix_genre_persian_rock
        "pop" -> R.string.jix_genre_pop
        "rock" -> R.string.jix_genre_rock
        "hiphop" -> R.string.jix_genre_hiphop
        "rnb" -> R.string.jix_genre_rnb
        "electronic" -> R.string.jix_genre_electronic
        "kpop" -> R.string.jix_genre_kpop
        "latin" -> R.string.jix_genre_latin
        "jazz" -> R.string.jix_genre_jazz
        "metal" -> R.string.jix_genre_metal
        "classical" -> R.string.jix_genre_classical
        "arabic" -> R.string.jix_genre_arabic
        "turkish" -> R.string.jix_genre_turkish
        else -> R.string.jix_genre_other
    }
