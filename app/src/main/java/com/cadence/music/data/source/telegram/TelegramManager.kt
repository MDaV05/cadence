package com.cadence.music.data.source.telegram

import android.content.Context
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

sealed interface TelegramAuthState {
    data object Uninitialized : TelegramAuthState
    data object WaitPhoneNumber : TelegramAuthState
    data class WaitCode(val phone: String) : TelegramAuthState
    data class WaitPassword(val hint: String?) : TelegramAuthState
    data object Ready : TelegramAuthState
    data class Error(val message: String) : TelegramAuthState
}

data class TelegramChatItem(
    val id: Long,
    val title: String,
    val typeName: String,
    val isSavedMessages: Boolean = false,
)

class TelegramManager internal constructor(
    private val appContext: Context?,
    private val nativeAvailable: () -> Boolean = {
        runCatching {
            System.loadLibrary("tdjni")
            true
        }.onFailure {
            runCatching { Log.w(TAG, "TDLib native library (tdjni) could not be loaded: ${it.message}") }
        }.getOrDefault(false)
    },
    private val clientFactory: (
        onUpdate: (TdApi.Object) -> Unit,
        onException: (Throwable) -> Unit,
    ) -> Any? = { onUpdate, onException ->
        Client.execute(TdApi.SetLogVerbosityLevel(1))
        Client.create(
            { update -> onUpdate(update) },
            { exception -> onException(exception) },
            null,
        )
    },
    private val rpcSender: (Any, TdApi.Function<*>, (TdApi.Object) -> Unit) -> Unit = { c, query, cb ->
        (c as Client).send(query, cb)
    },
    private val rpcCloser: (Any) -> Unit = { c ->
        (c as Client).send(TdApi.Close(), null)
    },
    private val tdDirsProvider: () -> Pair<File, File> = {
        val ctx = requireNotNull(appContext) { "Context required for TDLib directories" }
        File(ctx.filesDir, "tdlib_db") to File(ctx.cacheDir, "tdlib_files")
    },
    private val savedProxyApplier: (suspend () -> Unit)? = null,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _authState = MutableStateFlow<TelegramAuthState>(TelegramAuthState.Uninitialized)
    val authState: StateFlow<TelegramAuthState> = _authState.asStateFlow()
    private val _connectionState = MutableStateFlow<String>("Connecting...")
    val connectionState: StateFlow<String> = _connectionState.asStateFlow()

    @Volatile private var client: Any? = null
    private val started = AtomicBoolean(false)
    private val clientEpoch = AtomicLong(0L)
    private var pendingPhone: String = ""
    @Volatile private var cachedUserId: Long? = null
    val myUserId: Long? get() = cachedUserId

    // In-memory cache of resolved files and thumbnails
    private val remoteFileMap = ConcurrentHashMap<String, Int>()

    val isLibraryAvailable: Boolean by lazy { nativeAvailable() }

    fun isReady(): Boolean = _authState.value is TelegramAuthState.Ready

    @Synchronized
    private fun currentClient(): Any? = client

    @Synchronized
    private fun resetClientOnFailure(epoch: Long, message: String) {
        if (clientEpoch.get() != epoch) return
        clientEpoch.incrementAndGet()
        val old = client
        client = null
        started.set(false)
        old?.let { c -> runCatching { rpcCloser(c) } }
        _authState.value = TelegramAuthState.Error(message)
    }

    @Synchronized
    fun start() {
        if (!isLibraryAvailable) {
            _authState.value = TelegramAuthState.Error("TDLib native binaries are not supported on this platform")
            return
        }
        if (started.getAndSet(true)) return

        val epoch = clientEpoch.incrementAndGet()
        try {
            client = clientFactory(
                { update -> if (clientEpoch.get() == epoch) onUpdate(update, epoch) },
                { exception ->
                    if (clientEpoch.get() == epoch) {
                        runCatching { Log.e(TAG, "TDLib uncaught exception: ${exception.message}", exception) }
                        resetClientOnFailure(epoch, exception.message ?: "TDLib error")
                    }
                },
            )
            scope.launch {
                applySavedProxy()
            }
        } catch (t: Throwable) {
            if (t is CancellationException && t !is TimeoutCancellationException) throw t
            runCatching { Log.e(TAG, "Failed to initialize TDLib client: ${t.message}", t) }
            resetClientOnFailure(epoch, t.message ?: "Failed to start Telegram client")
        }
    }

    @Synchronized
    fun restart() {
        clientEpoch.incrementAndGet()
        started.set(false)
        client?.let { c -> runCatching { rpcCloser(c) } }
        client = null
        _authState.value = TelegramAuthState.Uninitialized
        start()
    }

    private fun onUpdate(update: TdApi.Object, epoch: Long) {
        when (update) {
            is TdApi.UpdateAuthorizationState -> {
                handleAuthState(update.authorizationState, epoch)
            }
            is TdApi.UpdateConnectionState -> {
                val stateName = when (update.state) {
                    is TdApi.ConnectionStateWaitingForNetwork -> "Waiting for network..."
                    is TdApi.ConnectionStateConnectingToProxy -> "Connecting to proxy..."
                    is TdApi.ConnectionStateConnecting -> "Connecting to Telegram..."
                    is TdApi.ConnectionStateUpdating -> "Updating..."
                    is TdApi.ConnectionStateReady -> "Connected"
                    else -> "Connecting..."
                }
                _connectionState.value = stateName
            }
            is TdApi.UpdateFile -> {
                // Background download progress
            }
        }
    }

    private fun handleAuthState(state: TdApi.AuthorizationState, epoch: Long) {
        when (state) {
            is TdApi.AuthorizationStateWaitTdlibParameters -> {
                scope.launch {
                    try {
                        val (dbDir, filesDir) = tdDirsProvider()
                        dbDir.mkdirs()
                        filesDir.mkdirs()
                        val params = TdApi.SetTdlibParameters().apply {
                            useTestDc = false
                            databaseDirectory = dbDir.absolutePath
                            filesDirectory = filesDir.absolutePath
                            databaseEncryptionKey = byteArrayOf()
                            useFileDatabase = true
                            useChatInfoDatabase = true
                            useMessageDatabase = true
                            useSecretChats = false
                            // Official Telegram Android app API credentials (safe and standard for open source clients)
                            apiId = 94575
                            apiHash = "a3406de8d171bb422bb6ddf3bbd800e2"
                            systemLanguageCode = "en"
                            deviceModel = "Android " + Build.MODEL
                            systemVersion = Build.VERSION.RELEASE ?: "Unknown"
                            applicationVersion = "0.14.1"
                        }
                        send(params)
                    } catch (t: Throwable) {
                        if (t is CancellationException && t !is TimeoutCancellationException) throw t
                        resetClientOnFailure(epoch, "Failed to set TDLib parameters: ${t.message}")
                    }
                }
            }
            is TdApi.AuthorizationStateWaitPhoneNumber -> {
                _authState.value = TelegramAuthState.WaitPhoneNumber
            }
            is TdApi.AuthorizationStateWaitCode -> {
                _authState.value = TelegramAuthState.WaitCode(pendingPhone)
            }
            is TdApi.AuthorizationStateWaitPassword -> {
                _authState.value = TelegramAuthState.WaitPassword(state.passwordHint)
            }
            is TdApi.AuthorizationStateReady -> {
                scope.launch {
                    val me = runCatching { send(TdApi.GetMe()) }.getOrNull()
                    cachedUserId = me?.id
                }
                _authState.value = TelegramAuthState.Ready
            }
            is TdApi.AuthorizationStateLoggingOut -> {
                _authState.value = TelegramAuthState.Uninitialized
            }
            is TdApi.AuthorizationStateClosed -> {
                started.set(false)
                client = null
                _authState.value = TelegramAuthState.Uninitialized
            }
        }
    }

    suspend fun <R : TdApi.Object> send(query: TdApi.Function<R>, timeoutMs: Long = 20_000): R =
        withTimeout(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                val c = currentClient() ?: run {
                    cont.resumeWithException(IllegalStateException("TDLib client not initialized"))
                    return@suspendCancellableCoroutine
                }
                rpcSender(c, query) { result ->
                    if (!cont.isActive) return@rpcSender
                    if (result is TdApi.Error) {
                        cont.resumeWithException(IOException(result.message ?: "Telegram error code ${result.code}"))
                    } else {
                        @Suppress("UNCHECKED_CAST")
                        cont.resume(result as R)
                    }
                }
            }
        }

    suspend fun sendPhoneNumber(phone: String) {
        val trimmed = phone.trim().replace(" ", "").replace("-", "")
        val formatted = if (trimmed.startsWith("+")) trimmed else "+$trimmed"
        pendingPhone = formatted

        start()

        // Wait up to 12s for TDLib parameters to be applied and state to reach WaitPhoneNumber
        val reached = withTimeoutOrNull(12_000) {
            authState.first { state ->
                state is TelegramAuthState.WaitPhoneNumber || state is TelegramAuthState.Ready || state is TelegramAuthState.Error
            }
        }

        if (reached == null) {
            val conn = _connectionState.value
            throw IOException("Telegram connection timed out ($conn). If Telegram is restricted in your region, please connect via VPN or set a proxy.")
        }

        val current = authState.value
        if (current is TelegramAuthState.Error) {
            throw IOException(current.message)
        }
        if (current is TelegramAuthState.Ready) {
            return
        }

        val settings = TdApi.PhoneNumberAuthenticationSettings().apply {
            allowFlashCall = false
            allowMissedCall = false
            isCurrentPhoneNumber = false
            allowSmsRetrieverApi = false
        }
        send(TdApi.SetAuthenticationPhoneNumber(formatted, settings), timeoutMs = 25_000)
    }

    suspend fun sendAuthCode(code: String) {
        send(TdApi.CheckAuthenticationCode(code.trim()), timeoutMs = 25_000)
    }

    suspend fun sendPassword(password: String) {
        send(TdApi.CheckAuthenticationPassword(password), timeoutMs = 25_000)
    }

    suspend fun sendBotToken(token: String) {
        val trimmed = token.trim()
        start()
        val reached = withTimeoutOrNull(12_000) {
            authState.first { state ->
                state is TelegramAuthState.WaitPhoneNumber || state is TelegramAuthState.Ready || state is TelegramAuthState.Error
            }
        }
        if (reached == null) {
            val conn = _connectionState.value
            throw IOException("Telegram connection timed out ($conn). Please check your internet or VPN.")
        }
        val current = authState.value
        if (current is TelegramAuthState.Error) throw IOException(current.message)
        if (current is TelegramAuthState.Ready) return
        send(TdApi.CheckAuthenticationBotToken(trimmed), timeoutMs = 25_000)
    }

    suspend fun addSocks5Proxy(server: String, port: Int, username: String = "", password: String = "") {
        val proxyType = TdApi.ProxyTypeSocks5(username, password)
        val proxy = TdApi.Proxy(server.trim(), port, proxyType)
        send(TdApi.AddProxy(proxy, true, "Cadence SOCKS5"), timeoutMs = 10_000)
    }

    suspend fun addMtprotoProxy(server: String, port: Int, secret: String) {
        val proxyType = TdApi.ProxyTypeMtproto(secret.trim())
        val proxy = TdApi.Proxy(server.trim(), port, proxyType)
        send(TdApi.AddProxy(proxy, true, "Cadence MTProto"), timeoutMs = 10_000)
    }

    suspend fun disableProxy() {
        runCatching { send(TdApi.DisableProxy(), timeoutMs = 5_000) }
    }

    data class ParsedProxy(
        val type: String,
        val server: String,
        val port: Int,
        val secret: String = "",
        val username: String = "",
        val password: String = "",
    )

    fun parseProxyUrl(raw: String): ParsedProxy? = Companion.parseProxyUrl(raw)

    suspend fun applySavedProxy() {
        savedProxyApplier?.let { it(); return }
        val ctx = appContext ?: return
        val prefs = com.cadence.music.data.prefs.Prefs(ctx)
        if (!prefs.tgProxyEnabled || prefs.tgProxyHost.isBlank()) {
            disableProxy()
            return
        }
        try {
            if (prefs.tgProxyType.equals("SOCKS5", ignoreCase = true)) {
                addSocks5Proxy(prefs.tgProxyHost, prefs.tgProxyPort, prefs.tgProxyUser, prefs.tgProxyPass)
            } else {
                addMtprotoProxy(prefs.tgProxyHost, prefs.tgProxyPort, prefs.tgProxySecret)
            }
        } catch (e: Exception) {
            runCatching { Log.e(TAG, "Failed to apply saved proxy: ${e.message}", e) }
        }
    }

    private val chatTitleCache = ConcurrentHashMap<Long, String>()

    suspend fun getMe(): TdApi.User? {
        val me = runCatching { send(TdApi.GetMe()) }.getOrNull()
        if (me != null) cachedUserId = me.id
        return me
    }

    suspend fun getMyUserId(): Long? = cachedUserId ?: getMe()?.id

    suspend fun getChat(chatId: Long): TdApi.Chat? =
        runCatching { send(TdApi.GetChat(chatId)) }.getOrNull()

    suspend fun getChatTitle(chatId: Long): String? {
        chatTitleCache[chatId]?.let { return it }
        val chat = getChat(chatId)
        if (chat != null) {
            val title = chat.title.ifBlank { "Chat $chatId" }
            chatTitleCache[chatId] = title
            return title
        }
        return null
    }

    suspend fun logOut() {
        cachedUserId = null
        chatTitleCache.clear()
        remoteFileMap.clear()
        runCatching { send(TdApi.LogOut()) }
    }

    /** Returns chats the user has access to (Saved Messages, channels, groups). */
    suspend fun getChats(limit: Int = 100): List<TdApi.Chat> {
        if (!isReady()) return emptyList()
        val chats = mutableListOf<TdApi.Chat>()
        runCatching {
            send(TdApi.LoadChats(null, limit))
        }
        val chatList = runCatching {
            send(TdApi.GetChats(null, limit))
        }.getOrNull() ?: return emptyList()

        for (id in chatList.chatIds) {
            runCatching {
                send(TdApi.GetChat(id))
            }.getOrNull()?.let { chats += it }
        }
        return chats
    }

    /** Returns chats formatted for user selection in the UI. */
    suspend fun getAvailableMusicChats(limit: Int = 100): List<TelegramChatItem> {
        if (!isReady()) return emptyList()
        val me = getMe()
        val rawChats = getChats(limit)
        val result = mutableListOf<TelegramChatItem>()

        if (me != null) {
            val savedTitle = runCatching { send(TdApi.GetChat(me.id)) }.getOrNull()?.title?.ifBlank { "Saved Messages" } ?: "Saved Messages"
            chatTitleCache[me.id] = savedTitle
            result += TelegramChatItem(
                id = me.id,
                title = savedTitle,
                typeName = "Saved Messages",
                isSavedMessages = true,
            )
        }

        for (chat in rawChats) {
            if (me != null && chat.id == me.id) continue
            val typeName = when (val t = chat.type) {
                is TdApi.ChatTypeSupergroup -> if (t.isChannel) "Channel" else "Supergroup"
                is TdApi.ChatTypeBasicGroup -> "Group"
                is TdApi.ChatTypePrivate -> "Private Chat"
                is TdApi.ChatTypeSecret -> "Secret Chat"
                else -> "Chat"
            }
            val title = chat.title.ifBlank { "Chat ${chat.id}" }
            chatTitleCache[chat.id] = title
            result += TelegramChatItem(
                id = chat.id,
                title = title,
                typeName = typeName,
                isSavedMessages = false,
            )
        }
        return result
    }

    /** Searches and paginates all audio messages in the given chat. Throws on not-ready or TDLib errors. */
    suspend fun getAudioMessages(chatId: Long, maxCount: Int = Int.MAX_VALUE): List<TdApi.Message> {
        if (!isReady()) throw IllegalStateException("Telegram client not ready")
        val result = mutableListOf<TdApi.Message>()
        var fromMessageId = 0L
        val seenFromIds = HashSet<Long>()
        while (result.size < maxCount) {
            val batchSize = minOf(100, maxCount - result.size)
            val found = send(
                TdApi.SearchChatMessages(
                    chatId,
                    null,
                    "",
                    null,
                    fromMessageId,
                    0,
                    batchSize,
                    TdApi.SearchMessagesFilterAudio(),
                )
            )
            result.addAll(found.messages)
            if (found.nextFromMessageId == 0L || !seenFromIds.add(found.nextFromMessageId)) break
            fromMessageId = found.nextFromMessageId
        }
        return result
    }

    /** Resolves a permanent remote file id to a current TDLib file object. */
    suspend fun getRemoteFile(remoteFileId: String, fileType: TdApi.FileType = TdApi.FileTypeAudio()): TdApi.File {
        remoteFileMap[remoteFileId]?.let { cachedId ->
            runCatching { return send(TdApi.GetFile(cachedId)) }
        }
        val file = send(TdApi.GetRemoteFile(remoteFileId, fileType))
        remoteFileMap[remoteFileId] = file.id
        return file
    }

    suspend fun getFile(fileId: Int): TdApi.File = send(TdApi.GetFile(fileId))

    suspend fun downloadFile(
        fileId: Int,
        priority: Int = 32,
        offset: Long = 0,
        limit: Long = 0,
        synchronous: Boolean = false,
    ): TdApi.File = send(TdApi.DownloadFile(fileId, priority, offset, limit, synchronous))

    suspend fun downloadThumbnail(remoteFileId: String): String? {
        val file = runCatching { getRemoteFile(remoteFileId, TdApi.FileTypeThumbnail()) }.getOrNull() ?: return null
        if (file.local.isDownloadingCompleted && File(file.local.path).exists()) {
            return file.local.path
        }
        val downloaded = runCatching {
            downloadFile(file.id, priority = 32, offset = 0, limit = 0, synchronous = true)
        }.getOrNull()
        return downloaded?.local?.path?.takeIf { it.isNotEmpty() && File(it).exists() }
    }

    private val asyncDownloadQueue = Channel<Int>(Channel.UNLIMITED)
    private val queuedAsyncFileIds = ConcurrentHashMap.newKeySet<Int>()
    private val asyncWorkersStarted = AtomicBoolean(false)

    private fun ensureAsyncDownloadWorkers() {
        if (asyncWorkersStarted.getAndSet(true)) return
        repeat(ASYNC_DOWNLOAD_CONCURRENCY) {
            scope.launch {
                for (fileId in asyncDownloadQueue) {
                    try {
                        downloadFile(fileId, priority = 16, offset = 0, limit = 0, synchronous = false)
                    } catch (e: CancellationException) {
                        if (e !is TimeoutCancellationException) throw e
                    } catch (_: Exception) {
                    } finally {
                        queuedAsyncFileIds.remove(fileId)
                    }
                }
            }
        }
    }

    fun downloadFileAsync(fileId: Int) {
        if (!queuedAsyncFileIds.add(fileId)) return
        ensureAsyncDownloadWorkers()
        asyncDownloadQueue.trySend(fileId)
    }

    private val artworkPrefs by lazy {
        appContext?.getSharedPreferences("cadence_tg_artwork", Context.MODE_PRIVATE)
    }
    private val artworkFallback = ConcurrentHashMap<String, String>()

    fun registerAudioArtwork(audioRemoteId: String, thumbRemoteId: String) {
        val prefs = artworkPrefs
        if (prefs != null) prefs.edit().putString("audio_$audioRemoteId", thumbRemoteId).apply()
        else artworkFallback["audio_$audioRemoteId"] = thumbRemoteId
    }

    fun getAudioArtwork(audioRemoteId: String): String? =
        artworkPrefs?.getString("audio_$audioRemoteId", null) ?: artworkFallback["audio_$audioRemoteId"]

    fun registerChatArtwork(chatKey: String, photoRemoteId: String) {
        val prefs = artworkPrefs
        if (prefs != null) prefs.edit().putString("chat_$chatKey", photoRemoteId).apply()
        else artworkFallback["chat_$chatKey"] = photoRemoteId
    }

    fun getChatArtwork(chatKey: String): String? =
        artworkPrefs?.getString("chat_$chatKey", null) ?: artworkFallback["chat_$chatKey"]

    internal fun shutdownForTest() {
        clientEpoch.incrementAndGet()
        asyncDownloadQueue.close()
        client?.let { c -> runCatching { rpcCloser(c) } }
        client = null
        started.set(false)
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }

    suspend fun getLocalFilePath(remoteFileId: String): String? {
        val cachedId = remoteFileMap[remoteFileId] ?: runCatching {
            getRemoteFile(remoteFileId, TdApi.FileTypeThumbnail()).id
        }.getOrNull() ?: return null
        val file = runCatching { getFile(cachedId) }.getOrNull() ?: return null
        return file.local.path.takeIf { file.local.isDownloadingCompleted && it.isNotEmpty() && File(it).exists() }
    }

    suspend fun cancelDownload(fileId: Int) {
        runCatching { send(TdApi.CancelDownloadFile(fileId, false)) }
    }

    suspend fun getDownloadedPrefix(fileId: Int, offset: Long): Long =
        runCatching {
            send(TdApi.GetFileDownloadedPrefixSize(fileId, offset)).size
        }.getOrDefault(0L)

    companion object {
        private const val TAG = "TelegramManager"
        private const val ASYNC_DOWNLOAD_CONCURRENCY = 4

        @Volatile private var instance: TelegramManager? = null

        fun get(context: Context): TelegramManager =
            instance ?: synchronized(this) {
                instance ?: TelegramManager(context.applicationContext).also {
                    instance = it
                    it.start()
                }
            }

        private fun isTelegramHost(host: String?): Boolean =
            host != null && (
                host.equals("t.me", ignoreCase = true) ||
                    host.endsWith(".t.me", ignoreCase = true) ||
                    host.equals("telegram.me", ignoreCase = true) ||
                    host.endsWith(".telegram.me", ignoreCase = true)
                )

        fun parseProxyUrl(raw: String): ParsedProxy? {
            val text = raw.trim()
            if (text.isBlank()) return null
            return runCatching {
                val clean = if (text.startsWith("tg://", ignoreCase = true)) {
                    text.replaceFirst(Regex("^tg://", RegexOption.IGNORE_CASE), "http://tg/")
                } else text
                val uri = java.net.URI(clean)
                val query = uri.rawQuery ?: ""
                val queryParams = query.split("&").associate {
                    val idx = it.indexOf('=')
                    if (idx != -1) {
                        java.net.URLDecoder.decode(it.substring(0, idx), "UTF-8") to
                            java.net.URLDecoder.decode(it.substring(idx + 1), "UTF-8")
                    } else it to ""
                }

                val isTgProxy = text.startsWith("tg://proxy", ignoreCase = true) ||
                    isTelegramHost(uri.host) && uri.path == "/proxy"
                if (isTgProxy) {
                    val server = queryParams["server"] ?: return null
                    val port = queryParams["port"]?.toIntOrNull() ?: 443
                    val secret = queryParams["secret"] ?: ""
                    return ParsedProxy(type = "MTPROTO", server = server, port = port, secret = secret)
                }

                val isTgSocks = text.startsWith("tg://socks", ignoreCase = true) ||
                    isTelegramHost(uri.host) && uri.path == "/socks"
                if (isTgSocks) {
                    val server = queryParams["server"] ?: return null
                    val port = queryParams["port"]?.toIntOrNull() ?: 1080
                    val user = queryParams["user"] ?: ""
                    val pass = queryParams["pass"] ?: ""
                    return ParsedProxy(type = "SOCKS5", server = server, port = port, username = user, password = pass)
                }
                null
            }.getOrNull()
        }
    }
}
