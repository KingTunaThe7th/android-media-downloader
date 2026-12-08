package dev.mediagrab.data.extract

import dev.mediagrab.data.model.CandidateOrigin
import dev.mediagrab.data.model.MediaCandidate
import dev.mediagrab.data.model.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CandidateRankerTest {

    private val ranker = CandidateRanker()

    private fun candidate(
        url: String,
        kind: MediaKind,
        width: Int? = null,
        height: Int? = null,
        sizeBytes: Long? = null,
        origin: CandidateOrigin = CandidateOrigin.SCRIPT_SCAN,
    ) = MediaCandidate(
        url = url,
        kind = kind,
        width = width,
        height = height,
        sizeBytes = sizeBytes,
        origin = origin,
    )

    @Test
    fun `prefers a real video over a thumbnail`() {
        val ranked = ranker.rank(
            listOf(
                candidate("https://cdn.test/poster.jpg", MediaKind.IMAGE, 1200, 630, origin = CandidateOrigin.IMAGE_TAG),
                candidate("https://cdn.test/movie.mp4", MediaKind.VIDEO, 1920, 1080, origin = CandidateOrigin.VIDEO_TAG),
            ),
        )
        assertEquals(MediaKind.VIDEO, ranked.first().kind)
    }

    @Test
    fun `higher resolution wins among videos`() {
        val ranked = ranker.rank(
            listOf(
                candidate("https://cdn.test/low.mp4", MediaKind.VIDEO, 640, 360, origin = CandidateOrigin.VIDEO_TAG),
                candidate("https://cdn.test/high.mp4", MediaKind.VIDEO, 1920, 1080, origin = CandidateOrigin.VIDEO_TAG),
            ),
        )
        assertEquals("https://cdn.test/high.mp4", ranked.first().url)
    }

    @Test
    fun `penalises sprites logos and tracking pixels`() {
        val ranked = ranker.rank(
            listOf(
                candidate("https://cdn.test/sprite-sheet.mp4", MediaKind.VIDEO, 1920, 1080),
                candidate("https://cdn.test/film.mp4", MediaKind.VIDEO, 1280, 720),
                candidate("https://cdn.test/pixel.gif", MediaKind.IMAGE, 1, 1),
            ),
        ).filter { ranker.isPresentable(it) }

        assertEquals("https://cdn.test/film.mp4", ranked.first().url)
        assertTrue(ranked.none { it.url.contains("pixel.gif") })
    }

    @Test
    fun `drops advertising hosts and ts segments`() {
        val ranked = ranker.rank(
            listOf(
                candidate("https://stats.doubleclick.net/x.mp4", MediaKind.VIDEO),
                candidate("https://cdn.test/seg.ts", MediaKind.VIDEO),
                candidate("https://cdn.test/real.mp4", MediaKind.VIDEO),
            ),
        )
        assertEquals(1, ranked.size)
        assertEquals("https://cdn.test/real.mp4", ranked.first().url)
    }

    @Test
    fun `isPresentable rejects junk that survived filtering`() {
        assertFalse(ranker.isPresentable(candidate("https://cdn.test/logo.png", MediaKind.IMAGE, 40, 40)))
        assertTrue(ranker.isPresentable(candidate("https://cdn.test/clip.mp4", MediaKind.VIDEO, 1280, 720)))
    }

    @Test
    fun `best returns null for an empty list`() {
        assertEquals(null, ranker.best(emptyList()))
    }

    @Test
    fun `large known sizes score slightly better`() {
        val big = ranker.score(candidate("https://cdn.test/a.mp4", MediaKind.VIDEO, 1280, 720, 40L * 1024 * 1024))
        val small = ranker.score(candidate("https://cdn.test/b.mp4", MediaKind.VIDEO, 1280, 720, 5L * 1024))
        assertTrue(big > small)
    }

    @Test
    fun `preview clips rank below the real file`() {
        // Shape observed on tube sites: a 4-second teaser next to the actual /get_file/ video.
        val ranked = ranker.rank(
            listOf(
                candidate(
                    "https://cdn.test/contents/videos_screenshots/3129000/3129879/preview_preview.mp4",
                    MediaKind.VIDEO,
                ),
                candidate("https://cdn.test/get_file/58/25fc4dc2/3129000/3129879/3129879.mp4", MediaKind.VIDEO),
            ),
        ).filter { ranker.isPresentable(it) }

        assertEquals("https://cdn.test/get_file/58/25fc4dc2/3129000/3129879/3129879.mp4", ranked.first().url)
    }
}
