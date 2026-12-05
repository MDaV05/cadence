package com.cadence.music.playback

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.widget.RemoteViews
import androidx.core.graphics.createBitmap
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import coil.imageLoader
import coil.request.ImageRequest
import coil.size.Scale
import com.cadence.music.CadenceApp
import com.cadence.music.MainActivity
import com.cadence.music.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

class PlayerWidget : AppWidgetProvider() {

    internal data class CenterCropTransform(val scale: Float, val dx: Float, val dy: Float)

    internal class PushSequencer {
        private val seq = AtomicLong(0L)
        fun next(): Long = seq.incrementAndGet()
        fun isCurrent(token: Long): Boolean = seq.get() == token
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        requestUpdate(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        onWidgetDisabled(context)
    }

    companion object {
        const val ACTION_TOGGLE = "com.cadence.music.WIDGET_TOGGLE"
        const val ACTION_NEXT = "com.cadence.music.WIDGET_NEXT"
        const val ACTION_PREV = "com.cadence.music.WIDGET_PREV"

        internal const val WIDGET_PENDING_INTENT_FLAGS =
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

        internal val actionReceiverClass: Class<*> = WidgetActionReceiver::class.java

        private const val GO_ASYNC_TIMEOUT_MS = 5_000L
        private const val CONTROLLER_CONNECT_TIMEOUT_MS = 4_000L
        private const val CONTROLLER_IDLE_RELEASE_MS = 10_000L
        private const val COMPACT_ART_DP = 46f
        private const val LARGE_ART_DP = 80f
        private const val ART_CORNER_DP = 14f

        private val widgetScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private val controllerMutex = Mutex()
        private val pushSequencer = PushSequencer()

        @Volatile private var cached: MediaController? = null
        private var idleReleaseJob: Job? = null
        private var activeControllerUsers = 0
        @Volatile private var updateJob: Job? = null
        @Volatile private var pushJob: Job? = null

        private val disconnectWatcher = object : MediaController.Listener {
            override fun onDisconnected(controller: MediaController) {
                if (cached === controller) cached = null
            }
        }

        private suspend fun <T> withController(
            context: Context,
            block: suspend (MediaController) -> T,
        ): T? {
            idleReleaseJob?.cancel()
            idleReleaseJob = null
            val appContext = context.applicationContext
            val controller = controllerMutex.withLock {
                cached?.takeIf { it.isConnected } ?: run {
                    val token = SessionToken(appContext, ComponentName(appContext, PlaybackService::class.java))
                    val future = MediaController.Builder(appContext, token)
                        .setListener(disconnectWatcher)
                        .buildAsync()
                    try {
                        withTimeoutOrNull(CONTROLLER_CONNECT_TIMEOUT_MS) { future.await() }
                            ?.also { cached = it }
                            ?: run {
                                future.cancel(true)
                                null
                            }
                    } catch (t: Throwable) {
                        future.cancel(true)
                        if (future.isDone && !future.isCancelled) {
                            runCatching { future.get()?.release() }
                        }
                        throw t
                    }
                }
            } ?: return null
            activeControllerUsers++
            return try {
                block(controller)
            } finally {
                activeControllerUsers--
                scheduleIdleRelease()
            }
        }

        private fun scheduleIdleRelease() {
            idleReleaseJob?.cancel()
            idleReleaseJob = widgetScope.launch {
                delay(CONTROLLER_IDLE_RELEASE_MS)
                if (activeControllerUsers == 0) {
                    releaseCachedController()
                }
            }
        }

        private fun releaseCachedController() {
            idleReleaseJob?.cancel()
            idleReleaseJob = null
            val c = cached ?: return
            cached = null
            runCatching { c.release() }
        }

        internal fun onWidgetDisabled(context: Context) {
            val appContext = context.applicationContext
            val manager = AppWidgetManager.getInstance(appContext)
            val compactIds = manager.getAppWidgetIds(ComponentName(appContext, PlayerWidget::class.java))
            val largeIds = manager.getAppWidgetIds(ComponentName(appContext, LargePlayerWidget::class.java))
            if (compactIds.isEmpty() && largeIds.isEmpty()) {
                widgetScope.launch {
                    if (activeControllerUsers == 0) releaseCachedController()
                }
            }
        }

        fun requestUpdate(context: Context) {
            val appContext = context.applicationContext
            synchronized(this) {
                updateJob?.cancel()
                updateJob = widgetScope.launch {
                    try {
                        val snapshot = withController(appContext) { c ->
                            val item = c.currentMediaItem
                            Triple(
                                item?.mediaMetadata?.title?.toString() ?: "Cadence",
                                item?.mediaMetadata?.artist?.toString() ?: "Ready to play",
                                c.isPlaying to item?.mediaId,
                            )
                        }
                        val title = snapshot?.first ?: "Cadence"
                        val artist = snapshot?.second ?: "Ready to play"
                        val playing = snapshot?.third?.first == true
                        val mediaId = snapshot?.third?.second
                        val container = (appContext as? CadenceApp)?.container
                        val artUrl = if (mediaId != null && container != null) {
                            withContext(Dispatchers.IO) {
                                val entity = container.database.trackDao().byServerId(mediaId)
                                if (entity != null) container.artResolver.urlFor(entity) else null
                            }
                        } else null

                        push(
                            context = appContext,
                            title = title,
                            artist = artist,
                            playing = playing,
                            artUrl = artUrl,
                        )
                    } catch (_: Exception) {
                        push(
                            context = appContext,
                            title = "Cadence",
                            artist = "Ready to play",
                            playing = false,
                            artUrl = null,
                        )
                    }
                }
            }
        }

        internal fun isTransportAction(action: String?): Boolean =
            action == ACTION_TOGGLE || action == ACTION_NEXT || action == ACTION_PREV

        internal fun executeTransportAction(action: String?, player: Player): Boolean {
            when (action) {
                ACTION_TOGGLE -> if (player.isPlaying) player.pause() else player.play()
                ACTION_NEXT -> player.seekToNextMediaItem()
                ACTION_PREV -> player.seekToPreviousMediaItem()
                else -> return false
            }
            return true
        }

        internal fun handleTransportAction(
            context: Context,
            action: String?,
            onFinished: () -> Unit,
        ) {
            if (!isTransportAction(action)) {
                onFinished()
                return
            }
            widgetScope.launch {
                try {
                    withTimeoutOrNull(GO_ASYNC_TIMEOUT_MS) {
                        withController(context) { c ->
                            executeTransportAction(action, c)
                        }
                    }
                } finally {
                    onFinished()
                }
            }
        }

        private fun togglePending(context: Context, action: String) =
            PendingIntent.getBroadcast(
                context,
                action.hashCode(),
                Intent(context, actionReceiverClass).setAction(action),
                WIDGET_PENDING_INTENT_FLAGS,
            )

        private fun openAppPending(context: Context) =
            PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                WIDGET_PENDING_INTENT_FLAGS,
            )

        internal fun dpToPx(dp: Float, density: Float): Float = dp * density

        internal fun centerCropTransform(
            srcWidth: Int,
            srcHeight: Int,
            targetSizePx: Int,
        ): CenterCropTransform {
            if (srcWidth <= 0 || srcHeight <= 0 || targetSizePx <= 0) {
                return CenterCropTransform(1f, 0f, 0f)
            }
            val scale = maxOf(targetSizePx.toFloat() / srcWidth, targetSizePx.toFloat() / srcHeight)
            val dx = (targetSizePx - srcWidth * scale) / 2f
            val dy = (targetSizePx - srcHeight * scale) / 2f
            return CenterCropTransform(scale, dx, dy)
        }

        internal fun roundBitmap(src: Bitmap, cornerRadiusPx: Float): Bitmap {
            return try {
                val output = createBitmap(src.width, src.height)
                val canvas = Canvas(output)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG)
                val shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                paint.shader = shader
                val rect = RectF(0f, 0f, src.width.toFloat(), src.height.toFloat())
                canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, paint)
                output
            } catch (_: Exception) {
                src
            }
        }

        internal fun roundSquareBitmap(src: Bitmap, targetSizePx: Int, cornerRadiusPx: Float): Bitmap {
            if (targetSizePx <= 0 || src.width <= 0 || src.height <= 0) return src
            return try {
                val output = createBitmap(targetSizePx, targetSizePx)
                val canvas = Canvas(output)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                val shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                val t = centerCropTransform(src.width, src.height, targetSizePx)
                val matrix = Matrix().apply {
                    setScale(t.scale, t.scale)
                    postTranslate(t.dx, t.dy)
                }
                shader.setLocalMatrix(matrix)
                paint.shader = shader
                val rect = RectF(0f, 0f, targetSizePx.toFloat(), targetSizePx.toFloat())
                canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, paint)
                output
            } catch (_: Exception) {
                src
            }
        }

        /** Push current playback state into every compact and large widget instance. */
        fun push(
            context: Context,
            title: String,
            artist: String,
            playing: Boolean,
            artUrl: String? = null,
        ) {
            val appContext = context.applicationContext
            val seq = pushSequencer.next()
            synchronized(this) {
                pushJob?.cancel()
                pushJob = widgetScope.launch {
                    val manager = AppWidgetManager.getInstance(appContext)
                    val compactComponent = ComponentName(appContext, PlayerWidget::class.java)
                    val largeComponent = ComponentName(appContext, LargePlayerWidget::class.java)

                    val compactIds = manager.getAppWidgetIds(compactComponent)
                    val largeIds = manager.getAppWidgetIds(largeComponent)

                    if (compactIds.isEmpty() && largeIds.isEmpty()) return@launch

                    val density = appContext.resources.displayMetrics.density
                    val compactArtPx = dpToPx(COMPACT_ART_DP, density).roundToInt().coerceAtLeast(1)
                    val largeArtPx = dpToPx(LARGE_ART_DP, density).roundToInt().coerceAtLeast(1)
                    val cornerPx = dpToPx(ART_CORNER_DP, density)

                    val rawBitmap = if (!artUrl.isNullOrBlank()) {
                        withContext(Dispatchers.IO) {
                            try {
                                val request = ImageRequest.Builder(appContext)
                                    .data(artUrl)
                                    .size(largeArtPx, largeArtPx)
                                    .scale(Scale.FILL)
                                    .allowHardware(false) // RemoteViews requires software bitmaps
                                    .build()
                                val result = appContext.imageLoader.execute(request)
                                (result.drawable as? BitmapDrawable)?.bitmap
                            } catch (_: Exception) {
                                null
                            }
                        }
                    } else null

                    ensureActive()
                    if (!pushSequencer.isCurrent(seq)) return@launch

                    val compactBitmap = if (compactIds.isNotEmpty() && rawBitmap != null) {
                        withContext(Dispatchers.Default) {
                            roundSquareBitmap(rawBitmap, compactArtPx, cornerPx)
                        }
                    } else null
                    val largeBitmap = if (largeIds.isNotEmpty() && rawBitmap != null) {
                        withContext(Dispatchers.Default) {
                            roundSquareBitmap(rawBitmap, largeArtPx, cornerPx)
                        }
                    } else null

                    ensureActive()
                    if (!pushSequencer.isCurrent(seq)) return@launch

                    val openIntent = openAppPending(appContext)
                    val prevIntent = togglePending(appContext, ACTION_PREV)
                    val toggleIntent = togglePending(appContext, ACTION_TOGGLE)
                    val nextIntent = togglePending(appContext, ACTION_NEXT)

                    val playPauseRes = if (playing) R.drawable.ic_widget_pause else R.drawable.ic_widget_play

                    // Update Compact Widget instances
                    if (compactIds.isNotEmpty()) {
                        val views = RemoteViews(appContext.packageName, R.layout.widget_player).apply {
                            setTextViewText(R.id.w_title, title.ifBlank { "Cadence" })
                            setTextViewText(R.id.w_artist, artist.ifBlank { "Ready to play" })
                            setImageViewResource(R.id.w_toggle, playPauseRes)
                            if (compactBitmap != null) {
                                setImageViewBitmap(R.id.w_art, compactBitmap)
                            } else {
                                setImageViewResource(R.id.w_art, R.drawable.ic_widget_music)
                            }
                            setOnClickPendingIntent(R.id.w_root, openIntent)
                            setOnClickPendingIntent(R.id.w_art, openIntent)
                            setOnClickPendingIntent(R.id.w_info, openIntent)
                            setOnClickPendingIntent(R.id.w_prev, prevIntent)
                            setOnClickPendingIntent(R.id.w_toggle, toggleIntent)
                            setOnClickPendingIntent(R.id.w_next, nextIntent)
                        }
                        manager.updateAppWidget(compactComponent, views)
                    }

                    // Update Large Widget instances
                    if (largeIds.isNotEmpty()) {
                        val views = RemoteViews(appContext.packageName, R.layout.widget_large_player).apply {
                            setTextViewText(R.id.w_title, title.ifBlank { "Cadence" })
                            setTextViewText(R.id.w_artist, artist.ifBlank { "Ready to play" })
                            setImageViewResource(R.id.w_toggle, playPauseRes)
                            if (largeBitmap != null) {
                                setImageViewBitmap(R.id.w_art, largeBitmap)
                            } else {
                                setImageViewResource(R.id.w_art, R.drawable.ic_widget_music)
                            }
                            setOnClickPendingIntent(R.id.w_root, openIntent)
                            setOnClickPendingIntent(R.id.w_art, openIntent)
                            setOnClickPendingIntent(R.id.w_info, openIntent)
                            setOnClickPendingIntent(R.id.w_prev, prevIntent)
                            setOnClickPendingIntent(R.id.w_toggle, toggleIntent)
                            setOnClickPendingIntent(R.id.w_next, nextIntent)
                        }
                        manager.updateAppWidget(largeComponent, views)
                    }
                }
            }
        }
    }
}
