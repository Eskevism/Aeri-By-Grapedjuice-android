// This file is a compile-time placeholder matching the exact UniFFI 0.29 public API
// of `ytm-core/src/ffi/`. In GitHub Actions, `uniffi-bindgen` overwrites this file
// with the real JNA bindings generated from `target/aarch64-linux-android/release/libytm_core.so`.
@file:Suppress("unused", "UNUSED_PARAMETER")

package uniffi.ytm_core

sealed class CoreException(message: String) : Exception(message) {
  class Network(val detail: String) : CoreException(detail)
  class BotCheck : CoreException("bot check triggered")
  class NotSignedIn : CoreException("not signed in")
  class NotImplemented(val detail: String) : CoreException(detail)
  class InvalidArgument(val detail: String) : CoreException(detail)
  class Storage(val detail: String) : CoreException(detail)
  class Solver(val detail: String) : CoreException(detail)
  class Internal(val detail: String) : CoreException(detail)
}

data class CoreConfig(
  var dataDir: String,
  var uiLanguage: String?,
  var systemLocales: List<String>,
  var contentHl: String?,
  var contentGl: String?,
  var tzName: String,
  var utcOffsetMinutes: Int,
  var proxyUrl: String?,
)

enum class AudioCodec {
  OPUS,
  AAC,
  UNKNOWN,
}

enum class StreamOrigin {
  VISION_OS,
  VISION_OS_HLS,
  IOS_PRODUCER,
  WEB_REMIX,
}

enum class AudioQualityPref {
  PLAY,
  OPUS,
  AAC,
}

data class CropRect(
  var left: Float,
  var top: Float,
  var right: Float,
  var bottom: Float,
)

data class Thumb(
  var url: String,
  var width: UInt,
  var height: UInt,
  var crop: CropRect?,
)

data class Track(
  var videoId: String,
  var title: String,
  var artist: String,
  var artistId: String?,
  var album: String?,
  var albumId: String?,
  var durationSecs: UInt?,
  var thumbnailUrl: String?,
  var explicit: Boolean,
  var isVideo: Boolean,
)

sealed class LinkTarget {
  data class Album(var browseId: String) : LinkTarget()
  data class Artist(var browseId: String) : LinkTarget()
  data class Playlist(var playlistId: String) : LinkTarget()
}

sealed class ParsedLink {
  data class Song(var id: String, var list: String?, var startSecs: UInt?) : ParsedLink()
  data class Page(var target: LinkTarget) : ParsedLink()
  data class Resolve(var url: String) : ParsedLink()
  data class Search(var query: String, var service: String) : ParsedLink()
  data class External(var service: String, var kind: String, var url: String) : ParsedLink()
}

data class Card(
  var title: String,
  var subtitle: String,
  var thumbnailUrl: String?,
  var videoId: String?,
  var target: LinkTarget?,
)

enum class ShelfKind {
  QUICK_PICKS,
  CAROUSEL,
  LIST,
  CHARTS,
}

data class Shelf(
  var title: String,
  var kind: ShelfKind,
  var cards: List<Card>,
  var tracks: List<Track>,
)

data class ResolvedAudio(
  var videoId: String,
  var url: String,
  var userAgent: String,
  var mimeType: String,
  var codec: AudioCodec,
  var bitrateBps: UInt,
  var origin: StreamOrigin,
  var isHls: Boolean,
  var loudnessDb: Float?,
  var expiresAtSecs: Long?,
)

data class MoodItem(
  var title: String,
  var browseId: String,
  var params: String?,
  var stripeColor: UInt?,
)

data class ExplorePage(
  var moods: List<MoodItem>,
  var shelves: List<Shelf>,
)

data class SongComment(
  var author: String,
  var text: String,
  var likeCount: String,
  var published: String,
)

data class CommentsPage(
  var comments: List<SongComment>,
  var hasMore: Boolean,
)

data class FileTags(
  var title: String? = null,
  var artist: String? = null,
  var album: String? = null,
  var genre: String? = null,
  var year: String? = null,
)

data class LibraryPage(
  var playlists: List<Card>,
  var albums: List<Card>,
  var artists: List<Card>,
)

enum class CollectionKind {
  PLAYLIST,
  ALBUM,
  ARTIST,
}

data class CollectionDetail(
  var id: String,
  var kind: CollectionKind,
  var title: String,
  var subtitle: String,
  var description: String?,
  var thumbnailUrl: String?,
  var tracks: List<Track>,
)

data class ArtistPage(
  var id: String,
  var name: String,
  var subscribers: String?,
  var description: String?,
  var thumbnailUrl: String?,
  var topSongs: List<Track>,
  var albums: List<Card>,
  var singles: List<Card>,
  var similarArtists: List<Card>,
)

enum class LyricsSync {
  NONE,
  LINE,
  WORD,
}

data class LyricPart(
  var startMs: Int,
  var endMs: Int,
  var text: String,
  var background: Boolean,
)

data class LyricLine(
  var startMs: Int,
  var endMs: Int,
  var text: String,
  var instrumental: Boolean,
  var parts: List<LyricPart>,
)

data class LyricsResult(
  var providerName: String,
  var sync: LyricsSync,
  var lines: List<LyricLine>,
  var songwriters: List<String>,
)

data class SkipSegment(
  var startMs: ULong,
  var endMs: ULong,
  var videoDurationSecs: Double,
)

data class CoreStatus(
  var version: String,
  var uiLanguage: String,
  var contentHl: String,
  var contentGl: String,
  var signedIn: Boolean,
  var solverReady: Boolean,
  var visionosHlsSticky: Boolean,
  var proxyConfigured: Boolean,
  var tzName: String,
)

sealed class CoreEvent {
  data class SessionChanged(var signedIn: Boolean, var accountName: String?) : CoreEvent()
  data class SolverReady(var playerId: String, var sts: UInt) : CoreEvent()
  data class VisionOsHlsSticky(var enabled: Boolean) : CoreEvent()
  data class RateLimited(var retryAfterSecs: UInt) : CoreEvent()
  data class ErrorNotice(var message: String) : CoreEvent()
}

enum class SongRating {
  NONE,
  LIKE,
  DISLIKE,
}

data class HistoryEntry(
  var videoId: String,
  var title: String,
  var artist: String,
  var artistId: String?,
  var album: String?,
  var durationSecs: UInt?,
  var thumbnailUrl: String?,
  var playedAtMs: Long,
  var playCount: UInt,
)

enum class ReverbRoom {
  ROOM,
  HALL,
  BIG_HALL,
}

data class TempoState(
  var speed: Float,
  var keepPitch: Boolean,
  var pitchSemitones: Int,
  var pitchRatio: Float,
)

data class TempoStages(
  var stretch: Float,
  var resample: Float,
)

interface SecretStore {
  fun getSecret(key: String): String?
  fun setSecret(key: String, value: String): Boolean
  fun deleteSecret(key: String): Boolean
}

interface EventListener {
  fun onEvent(event: CoreEvent)
}

class CoreHandle(
  config: CoreConfig,
  secrets: SecretStore,
  listener: EventListener,
) : AutoCloseable {
  init {
    // Load the real native library when present (arm64-v8a built by GitHub Actions).
    // Throws UnsatisfiedLinkError in preview builds that omit libytm_core.so.
    System.loadLibrary("ytm_core")
    throw UnsatisfiedLinkError("UniFFI stub active: run uniffi-bindgen via GitHub Actions")
  }

  fun status(): CoreStatus = error("UniFFI stub")
  fun setCookie(cookieHeader: String): Unit = error("UniFFI stub")
  fun logout(): Unit = error("UniFFI stub")
  fun updateClock(tzName: String, utcOffsetMinutes: Int): Unit = error("UniFFI stub")
  fun setContentLocale(hl: String?, gl: String?): Unit = error("UniFFI stub")
  fun setProxy(proxyUrl: String?): Unit = error("UniFFI stub")
  fun markVisionosHls(): Unit = error("UniFFI stub")
  fun markStreamRefused(videoId: String, origin: StreamOrigin): Unit = error("UniFFI stub")
  fun parseLink(text: String): ParsedLink? = error("UniFFI stub")
  fun formatCount(count: ULong): String = error("UniFFI stub")
  fun warmSolver(): Unit = error("UniFFI stub")
  fun homeShelves(): List<Shelf> = error("UniFFI stub")
  fun searchTracks(query: String): List<Track> = error("UniFFI stub")
  fun explorePage(): ExplorePage = error("UniFFI stub")
  fun browseMood(browseId: String, params: String?): List<Shelf> = error("UniFFI stub")
  fun libraryPage(): LibraryPage = error("UniFFI stub")
  fun openCollection(browseId: String): CollectionDetail = error("UniFFI stub")
  fun openArtist(browseId: String): ArtistPage = error("UniFFI stub")
  fun findArtist(name: String): String? = error("UniFFI stub")
  fun fetchLyrics(
    videoId: String,
    title: String,
    artist: String,
    album: String?,
    durationSecs: UInt?,
  ): LyricsResult? = error("UniFFI stub")
  fun skipSegments(videoId: String): List<SkipSegment> = error("UniFFI stub")
  fun resolveAudio(videoId: String, quality: AudioQualityPref): ResolvedAudio = error("UniFFI stub")
  fun fetchLyricsUncached(
    videoId: String,
    title: String,
    artist: String,
    album: String?,
    durationSecs: UInt?,
  ): LyricsResult? = error("UniFFI stub")
  fun cachedLyrics(videoId: String): LyricsResult? = error("UniFFI stub")
  fun clearLyricsCache(): Unit = error("UniFFI stub")
  fun recordPlay(track: Track): Unit = error("UniFFI stub")
  fun historyEntries(limit: UInt): List<HistoryEntry> = error("UniFFI stub")
  fun removeHistoryEntry(videoId: String): Unit = error("UniFFI stub")
  fun clearHistory(): Unit = error("UniFFI stub")
  fun resolveExternalLink(service: String, kind: String, url: String): List<Track> = error("UniFFI stub")
  fun rateSong(videoId: String, rating: SongRating): Unit = error("UniFFI stub")
  fun songRating(videoId: String): SongRating = error("UniFFI stub")
  fun likedSongIds(): List<String> = error("UniFFI stub")
  fun shuffleTracks(tracks: List<Track>, currentVideoId: String?): List<Track> = error("UniFFI stub")
  fun relatedShelves(videoId: String): List<Shelf> = error("UniFFI stub")
  fun createPlaylist(title: String, videoIds: List<String>): String = error("UniFFI stub")
  fun addToPlaylist(playlistId: String, videoIds: List<String>, skipDuplicates: Boolean): Unit = error("UniFFI stub")
  fun songComments(videoId: String): CommentsPage? = error("UniFFI stub")
  fun songCommentsMore(videoId: String): CommentsPage = error("UniFFI stub")
  fun readFileTags(filePath: String): FileTags = error("UniFFI stub")
  fun writeFileTags(filePath: String, title: String?, artist: String?, album: String?, genre: String?, year: String?): Unit = error("UniFFI stub")
  fun removeFromPlaylist(playlistId: String, videoIds: List<String>): Unit = error("UniFFI stub")
  fun editPlaylist(playlistId: String, title: String, description: String, privacy: String?): Unit = error("UniFFI stub")
  fun deletePlaylist(playlistId: String): Unit = error("UniFFI stub")
  fun offlinePlaylists(): List<CollectionDetail> = error("UniFFI stub")
  fun removeOfflinePlaylist(id: String): Unit = error("UniFFI stub")
  fun clearOfflinePlaylists(): Unit = error("UniFFI stub")
  fun setTempo(speed: Float, keepPitch: Boolean, pitchSemitones: Int): TempoState = error("UniFFI stub")
  fun tempoState(): TempoState = error("UniFFI stub")
  fun tempoStages(): TempoStages = error("UniFFI stub")
  fun tempoPitchRatioFor(semitones: Int): Float = error("UniFFI stub")
  fun tempoLowestSemitones(speed: Float, keepPitch: Boolean): Int = error("UniFFI stub")
  fun pushSpectrum(sampleRate: UInt, channels: UInt, samples: List<Float>): List<Float> = error("UniFFI stub")

  override fun close() {}
}

class AudioLimiter(sampleRate: UInt, channels: UInt) : AutoCloseable {
  fun setEnabled(enabled: Boolean): Unit = error("UniFFI stub")
  fun isEnabled(): Boolean = error("UniFFI stub")
  fun boost(): Unit = error("UniFFI stub")
  fun processInterleaved(samples: List<Float>): List<Float> = error("UniFFI stub")
  override fun close() {}
}

class AudioReverb(sampleRate: UInt) : AutoCloseable {
  fun setParams(amount: UInt, room: ReverbRoom): Unit = error("UniFFI stub")
  fun processInterleaved(samples: List<Float>): List<Float> = error("UniFFI stub")
  override fun close() {}
}

class TempoControl() : AutoCloseable {
  fun setSpeed(speed: Float): Unit = error("UniFFI stub")
  fun speed(): Float = error("UniFFI stub")
  fun setKeepPitch(keep: Boolean): Unit = error("UniFFI stub")
  fun keepPitch(): Boolean = error("UniFFI stub")
  fun setPitchSemitones(semitones: Int): Unit = error("UniFFI stub")
  fun pitchRatio(): Float = error("UniFFI stub")
  fun stages(): TempoStages = error("UniFFI stub")
  fun pitchRatioFor(semitones: Int): Float = error("UniFFI stub")
  fun lowestSemitones(speed: Float, keepPitch: Boolean): Int = error("UniFFI stub")
  fun resample(samples: List<Float>, channels: UInt, ratio: Float): List<Float> = error("UniFFI stub")
  override fun close() {}
}

class SpectrumAnalyzer(sampleRate: UInt, channels: UInt) : AutoCloseable {
  fun push(samples: List<Float>): List<Float> = error("UniFFI stub")
  fun bars(): List<Float> = error("UniFFI stub")
  override fun close() {}
}
