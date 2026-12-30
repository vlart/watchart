package dev.watchart.tv

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.tv.TvContract.PreviewPrograms as Program
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.graphics.drawable.toBitmap
import androidx.core.net.toUri
import androidx.tvprovider.media.tv.Channel
import androidx.tvprovider.media.tv.ChannelLogoUtils
import androidx.tvprovider.media.tv.TvContractCompat as Tv
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel as Queue
import kotlinx.coroutines.launch

@RequiresApi(26)
internal object HomePreview {
    private const val TAG = "WatchartPreview"
    // Keep the existing channel and its launcher placement across the preview upgrade.
    private const val CHANNEL_KEY = "watchart.preview.single"
    private val pending = Queue<Pair<Context, List<Watched>>>(Queue.CONFLATED)
    private val published = mutableMapOf<Long, Pair<Watched, Int>>()

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            for ((context, items) in pending) {
                try {
                    publish(context, items)
                } catch (e: Exception) {
                    Log.e(TAG, "Preview sync failed", e)
                }
            }
        }
    }

    fun link(id: Long) = "watchart://resume/$id".toUri()

    fun enqueue(context: Context, items: List<Watched>) {
        pending.trySend(context.applicationContext to items)
    }

    private fun publish(context: Context, items: List<Watched>) {
        val resolver = context.contentResolver
        val channels = Tv.Channels.CONTENT_URI
        val fields = arrayOf("_id", "internal_provider_id", "package_name")
        val existing = checkNotNull(resolver.query(channels, fields, null, null, null)).use { rows ->
            while (rows.moveToNext()) {
                if (rows.getString(2) == context.packageName && rows.getString(1) == CHANNEL_KEY)
                    return@use rows.getLong(0)
            }
            null
        }
        if (existing == null && items.isEmpty()) return
        val channel = existing ?: run {
            val home = Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN)
            val values = Channel.Builder().setType(Tv.Channels.TYPE_PREVIEW)
                .setInternalProviderId(CHANNEL_KEY).setDisplayName("Watchart")
                .setDescription("Продолжить просмотр").setAppLinkIntent(home).build().toContentValues()
            val id = ContentUris.parseId(checkNotNull(resolver.insert(channels, values)))
            val logo = requireNotNull(context.getDrawable(R.mipmap.ic_launcher)).toBitmap(240, 240)
            ChannelLogoUtils.storeChannelLogo(context, id, logo)
            id
        }

        syncChannel(context, channel, items)
        if (existing == null) Tv.requestChannelBrowsable(context, channel)
    }

    internal fun syncChannel(context: Context, channel: Long, items: List<Watched>) {
        val resolver = context.contentResolver
        val fields = arrayOf("_id", "internal_provider_id", "package_name")
        val programs = Program.CONTENT_URI
        val old = mutableListOf<Pair<Long,String?>>()
        checkNotNull(resolver.query(programs, fields + Program.COLUMN_CHANNEL_ID, null, null, null)).use { rows ->
            while (rows.moveToNext()) {
                if (rows.getString(2) == context.packageName && rows.getLong(3) == channel)
                    old += rows.getLong(0) to rows.getString(1)
            }
        }
        val plan = previewPlan(items, old)
        for (id in plan.remove) {
            resolver.delete(ContentUris.withAppendedId(programs, id), null, null)
            published.remove(id)
        }
        for ((key, item, weight, oldId) in plan.cards) {
            val revision = item to weight
            if (oldId != null && published[oldId] == revision) continue
            val film = item.film
            val progress = item.progress ?: continue
            val open = Intent(Intent.ACTION_VIEW, link(requireNotNull(film.id)), context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val values = ContentValues().apply {
                put(Program.COLUMN_CHANNEL_ID, channel)
                put(Program.COLUMN_INTERNAL_PROVIDER_ID, key)
                put(Program.COLUMN_WEIGHT, weight)
                put(Program.COLUMN_TYPE, if (film.kind == Kind.Series) Program.TYPE_TV_EPISODE else Program.TYPE_MOVIE)
                put(Program.COLUMN_TITLE, film.title)
                put(Program.COLUMN_INTENT_URI, open.toUri(Intent.URI_INTENT_SCHEME))
                put(Program.COLUMN_SHORT_DESCRIPTION, listOf(progress.label, item.status).filter { it.isNotBlank() }.joinToString(" · "))
                put(Program.COLUMN_DURATION_MILLIS, (progress.duration * 1000).toInt())
                put(Program.COLUMN_LAST_PLAYBACK_POSITION_MILLIS, (progress.position * 1000).toInt())
                put(Program.COLUMN_POSTER_ART_URI, film.backdrop ?: film.poster)
                put(Program.COLUMN_POSTER_ART_ASPECT_RATIO, if (film.backdrop != null) Program.ASPECT_RATIO_16_9
                    else Program.ASPECT_RATIO_2_3)
            }
            val id = if (oldId == null) ContentUris.parseId(checkNotNull(resolver.insert(programs, values)))
                else {
                    check(resolver.update(ContentUris.withAppendedId(programs, oldId), values, null, null) == 1)
                    oldId
                }
            published[id] = revision
        }
        Log.i(TAG, "Channel $channel, cards ${plan.cards.size}, removed ${plan.remove.size}")
    }
}
