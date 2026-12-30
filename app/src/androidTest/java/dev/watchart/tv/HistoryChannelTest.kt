package dev.watchart.tv

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.media.tv.TvContract.PreviewPrograms as Program
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.tvprovider.media.tv.Channel
import androidx.tvprovider.media.tv.TvContractCompat as Tv
import org.junit.Assert.*
import org.junit.Test

@SdkSuppress(minSdkVersion = 26)
class HistoryChannelTest {
    @Test fun isolatedPreviewLifecycle() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val cr = app.contentResolver
        val values = Channel.Builder().setType(Tv.Channels.TYPE_PREVIEW)
            .setDisplayName("Watchart test").setInternalProviderId("watchart.test.${System.nanoTime()}")
            .setAppLinkIntent(Intent(app, MainActivity::class.java).setAction(Intent.ACTION_MAIN))
            .build().toContentValues()
        val uri = checkNotNull(cr.insert(Tv.Channels.CONTENT_URI, values))
        try {
            val channel = ContentUris.parseId(uri)
            val storage = app.getSharedPreferences("history-test-$channel", Context.MODE_PRIVATE)
            fun rows(): List<Pair<String,Int>> {
                val result = mutableListOf<Pair<String,Int>>()
                checkNotNull(cr.query(Tv.PreviewPrograms.CONTENT_URI,
                    arrayOf("channel_id","intent_uri","weight"), null, null, null)).use { c ->
                    while (c.moveToNext()) if (c.getLong(0) == channel) {
                        val link = Intent.parseUri(c.getString(1),Intent.URI_INTENT_SCHEME)
                        result.add(link.dataString!! to c.getInt(2))
                    }
                }
                return result.sortedByDescending { it.second }
            }
            try {
                val history = History()
                history.attach(storage) { HomePreview.syncChannel(app,channel,it) }
                val movie = Film(101,"Test A", Kind.Movie, backdrop = "https://example.org/still.jpg")
                val series = Film(102,"Test B", Kind.Series)
                val pos = Progress(320.0,1400.0,null,null,"")
                history.record(movie,pos,true)
                history.record(series,pos.copy(season=2,episode=3),true)
                assertEquals(listOf("watchart://resume/102" to 2, "watchart://resume/101" to 1),rows())
                history.record(movie,pos.copy(position=400.0),true)
                assertEquals(listOf("watchart://resume/101" to 2, "watchart://resume/102" to 1),rows())
                val fields = arrayOf(Program.COLUMN_CHANNEL_ID, Program.COLUMN_TYPE, Program.COLUMN_TITLE,
                    Program.COLUMN_LAST_PLAYBACK_POSITION_MILLIS, Program.COLUMN_DURATION_MILLIS,
                    Program.COLUMN_POSTER_ART_URI, Program.COLUMN_POSTER_ART_ASPECT_RATIO)
                checkNotNull(cr.query(Program.CONTENT_URI, fields, null, null, null)).use { c ->
                    val types = mutableSetOf<Int>()
                    while (c.moveToNext()) {
                        if (c.getLong(0) != channel) continue
                        types.add(c.getInt(1))
                        assertEquals(1_400_000, c.getInt(4))
                        if (c.getInt(1) == Program.TYPE_MOVIE) {
                            assertEquals(movie.title, c.getString(2))
                            assertEquals(400_000, c.getInt(3))
                            assertEquals(movie.backdrop, c.getString(5))
                            assertEquals(Program.ASPECT_RATIO_16_9, c.getInt(6))
                        }
                    }
                    assertEquals(setOf(Program.TYPE_MOVIE, Program.TYPE_TV_EPISODE), types)
                }
                history.record(movie,pos.copy(ended=true),true)
                assertEquals("watchart://resume/102", rows().single().first)
                history.enable(false)
                assertTrue(rows().isEmpty())
                val restored = History()
                restored.attach(storage) { HomePreview.syncChannel(app,channel,it) }
                assertFalse(restored.enabled)
                assertEquals(2,restored.items.size)
                restored.enable(true)
                assertEquals(1,rows().size)
                restored.clear()
                assertTrue(rows().isEmpty())
            } finally {
                app.deleteSharedPreferences("history-test-$channel")
            }
        } finally {
            assertEquals(1,cr.delete(uri,null,null))
        }
    }
}
