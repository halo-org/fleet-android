package org.halo.fleet

import android.content.ContentResolver
import android.os.SystemClock
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.halo.fleet.api.ConnectionStatus
import org.halo.fleet.api.Connectivity
import org.halo.fleet.api.DefaultNetwork
import org.halo.fleet.api.FleetApi
import org.halo.fleet.api.LiveStreams
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.api.WriteOperation
import org.halo.fleet.api.discardUpload
import org.halo.fleet.api.isBlobId
import org.halo.fleet.api.upload
import org.halo.fleet.notifications.AgentNotifications
import org.halo.fleet.notifications.DeviceNotifications
import org.halo.fleet.providers.ProviderRegistry
import org.halo.fleet.providers.SignIns
import org.halo.fleet.roles.RoleDrafts
import org.halo.fleet.session.Session
import org.halo.fleet.shortcuts.AgentShortcuts
import org.halo.fleet.shortcuts.readyAgents
import org.halo.fleet.skills.SkillStore
import org.halo.fleet.sync.AgentCollection
import org.halo.fleet.sync.Inbox
import org.halo.fleet.sync.KnownAgents
import org.halo.fleet.sync.Roles
import org.halo.fleet.sync.RootSummary
import org.halo.fleet.ui.Request
import org.halo.fleet.ui.actions.AgentActions
import org.halo.fleet.ui.composer.Composer
import org.halo.fleet.ui.composer.DraftStore
import org.halo.fleet.ui.composer.NEW_AGENT
import org.halo.fleet.ui.composer.attachmentFiles
import org.halo.fleet.ui.conversation.BlobImages
import org.halo.fleet.ui.conversation.ConversationCache
import org.halo.fleet.ui.conversation.ReadingPositions
import org.halo.fleet.ui.conversation.videoPoster
import org.halo.fleet.ui.queue.MessageQueues
import org.halo.fleet.ui.roles.PageCache
import org.halo.fleet.ui.usage.UsageChoices
import org.halo.fleet.usage.UsageReader
import java.io.File
import kotlin.time.AbstractLongTimeSource
import kotlin.time.Duration.Companion.seconds
import kotlin.time.DurationUnit

/**
 * What lives as long as one signed-in session. It follows Fleet between
 * [start] and [stop], which the app calls as it enters and leaves the
 * foreground. Use it from the main thread, and [close] it when the session
 * ends.
 */
class SignedInSession(
    val session: Session,
    private val api: FleetApi,
    network: DefaultNetwork,
    drafts: File,
    val notifications: AgentNotifications,
    private val shortcuts: AgentShortcuts,
    val device: DeviceNotifications,
    openWebPage: (String) -> Boolean = { false },
    private val acceptSignInAddresses: (Boolean) -> Unit = {},
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutableForeground = MutableStateFlow(false)

    /** Whether the app is in the foreground, where it follows Fleet. */
    val foreground: StateFlow<Boolean> = mutableForeground.asStateFlow()
    private val mutableRetries = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val streams = LiveStreams()

    val roles = Roles(read = { api.request(session, it) })

    /** The providers and plugins the provider pages show, and their writes, which outlive the pages. */
    val providers = ProviderRegistry(scope) { request ->
        with(request) { api.request(session, path, method, body, key = null, version = version, create = create, timeout = timeout) }
    }

    /** Connection writes and OAuth sign-ins, which continue while the user moves around. */
    val signIns = SignIns(
        providers,
        openWebPage,
        // Even returning offline must recheck the deadline after sleep.
        canPoll = combine(foreground, network.online) { active, online -> active && online },
        // The sign-in deadline includes time spent in deep sleep.
        timeSource = object : AbstractLongTimeSource(DurationUnit.MILLISECONDS) {
            override fun read() = SystemClock.elapsedRealtime()
        },
    )

    /** Role and skill pages as last loaded, shown at once on the next visit. */
    val pages = PageCache()

    /** Fleet's skills and their files. */
    val skills = SkillStore(
        read = { api.request(session, it) },
        download = { api.download(session, it) },
        write = { api.write(session, it) },
    )

    private var findingSkills: Job? = null

    /** Finds whether this Fleet stores skills, for Settings to offer them, unless it is known or being found. */
    fun findSkills() {
        if (skills.available.value || findingSkills?.isActive == true) return
        findingSkills = scope.launch { runCatching { skills.list() } }
    }

    /** Fleet's token usage, and what Usage shows while the app is open. */
    val usage = UsageReader(read = { api.request(session, it) })
    val usageChoices = UsageChoices()

    private var findingUsage: Job? = null

    /** Finds whether this Fleet records usage, for Settings to offer it, unless it is known or being found. */
    fun findUsage() {
        if (usage.available.value || findingUsage?.isActive == true) return
        findingUsage = scope.launch { runCatching { usage.find() } }
    }

    /** Unsaved role edits, kept beside the drafts for this server. */
    val roleDrafts = RoleDrafts(File(drafts.parentFile, "${drafts.nameWithoutExtension}-roles.json"), scope)

    /** Agents seen outside the agent list, to name a nested subagent's parent and delete it with its root. */
    val knownAgents = KnownAgents()

    val agents = AgentCollection(
        scope,
        read = { api.request(session, it) },
        follow = { path, after -> api.subscribe(session, path, after) },
        known = knownAgents,
    )

    val images = BlobImages(
        fetch = { api.blob(session, it) },
        poster = { id -> videoPoster { start, length -> api.videoRange(session, id, start, length) } },
        transfers = scope,
        mediaSource = { api.mediaSource(session, it) },
        save = { id, output -> api.saveBlob(session, id, output) },
        mediaType = { id ->
            require(isBlobId(id))
            api.transfer(session, "/blobs/$id", "HEAD", timeout = 30.seconds)["Content-Type"]
        },
    )

    /** Drafts and sends, kept in [drafts] for this server whoever signs in. */
    val composer = Composer(
        scope,
        DraftStore(drafts, scope),
        write = { api.write(session, it) },
        upload = { upload, onProgress -> api.upload(session, upload, onProgress) },
        discardUpload = { api.discardUpload(session, it) },
        isDeleted = agents::isDeleted,
        removals = agents.removals,
        createStash = ::createStash,
    )

    private suspend fun createStash(agent: String, submit: suspend () -> Unit) {
        queues.of(agent).createStash(submit)
    }

    /** Where each agent was left, for when it opens again this session. */
    val positions = ReadingPositions()

    /** Conversations kept as they were left, so that returning to an agent shows it at once. */
    val conversations = ConversationCache(
        // Dispatched, so that a stream handed over as the app stops never connects.
        CoroutineScope(scope.coroutineContext + Dispatchers.Main),
        follow = { path, after -> api.subscribe(session, path, after) },
        agents = agents,
        positions = positions,
    )

    /** Changes to queued messages, which outlive the screen that made them. */
    val queues = MessageQueues(
        scope,
        write = { api.write(session, it) },
        read = { api.request(session, it) },
        messages = composer.messages,
        onRead = conversations::readMessages,
        onStashUnsupported = conversations::stashUnsupported,
        removals = agents.removals,
    )

    /** The status menu's writes and dialogs. */
    val actions = AgentActions(
        scope,
        write = { api.write(session, it) },
        read = { api.request(session, it) },
        removeTree = { agents.deleteTree(it, parent = null) },
        summaries = { agents.state.value.agents[it] },
        messages = composer.messages,
    )

    private val mutableHeldStall = MutableStateFlow<String?>(null)
    private var stallOwner: Any? = null

    /** The open agent's root, kept marked stalled while its notice holds through a retry. */
    val heldStall: StateFlow<String?> = mutableHeldStall.asStateFlow()

    /** **Retry now** and a regained network, which reload an open conversation that has not loaded. */
    val retries: SharedFlow<Unit> = mutableRetries.asSharedFlow()

    val connection = ConnectionStatus(
        scope,
        Connectivity(now = SystemClock::elapsedRealtime, online = { network.online.value }),
        network.online,
    )

    init {
        scope.launch {
            agents.state.map { it.status }.distinctUntilChanged().collect(streams::list)
        }
        scope.launch { streams.live.collect(connection::set) }
        scope.launch {
            // The composer forgets drafts and sends of deleted agents itself.
            agents.removals.collect(::agentsRemoved)
        }
        scope.launch {
            // An agent settled here or elsewhere no longer needs its notification.
            agents.state.collect { state ->
                notifications.dismissSettled { id -> (state.agents[id] as? RootSummary)?.inbox == Inbox.SETTLED }
            }
        }
        scope.launch {
            // Shortcuts follow the agents in Ready, once every one of them has loaded.
            combine(agents.state, roles.titles) { state, roleTitles -> if (state.complete) readyAgents(state, roleTitles) else null }
                .filterNotNull()
                .flowOn(Dispatchers.Default)
                .conflate()
                .collect { ready -> withContext(Dispatchers.IO) { shortcuts.show(ready) } }
        }
        scope.launch {
            // Addresses can be shared to the app only while a sign-in waits for one.
            snapshotFlow { signIns.awaitingAddress }.distinctUntilChanged().collect(acceptSignInAddresses)
        }
        scope.launch {
            network.regained.collect {
                if (!foreground.value) return@collect
                connection.restart()
                agents.reconnect()
                mutableRetries.tryEmit(Unit)
            }
        }
    }

    fun start() {
        mutableForeground.value = true
        // Returning gets a fresh chance to reconnect before a problem is reported.
        connection.restart()
        agents.start()
        conversations.start()
        scope.launch { roles.load() }
        device.sync(session)
    }

    fun stop() {
        mutableForeground.value = false
        agents.stop()
        conversations.stop()
    }

    /** Reads [path] from Fleet. */
    suspend fun read(path: String) = api.request(session, path)

    /** Sends a prepared write, retrying failures that may be temporary. */
    suspend fun write(operation: WriteOperation) = api.write(session, operation)

    /** Follows the event stream at [path] after revision [after]. */
    fun follow(path: String, after: String?) = api.subscribe(session, path, after)

    /** Reconnects at once, for **Retry now**. */
    fun retryNow() {
        agents.reconnect()
        mutableRetries.tryEmit(Unit)
    }

    /**
     * Reports the update stream of the conversation or list of subagents
     * [owner] shows, or null when it stops. Only the latest owner's report counts, since a closing
     * conversation may report after the next one opens.
     */
    fun conversationStatus(owner: Any, status: SubscriptionStatus?) = streams.conversation(owner, status)

    /**
     * Reports the root that the conversation [owner] shows marked stalled,
     * or null. Only the latest owner's report counts.
     */
    fun holdStall(owner: Any, root: String?) {
        if (root == null && stallOwner !== owner) return
        stallOwner = owner.takeIf { root != null }
        mutableHeldStall.value = root
    }

    private val sharing = Mutex()

    /**
     * Adds [shared] content to the draft of the agent it was shared to, or
     * of a new agent, after any shared before it. It runs in the session,
     * so the screen that took the share may stop without losing it.
     */
    fun share(shared: Request.Share, resolver: ContentResolver) {
        scope.launch {
            sharing.withLock {
                val draft = shared.agent ?: NEW_AGENT
                shared.text?.let { composer.share(draft, it) }
                if (shared.images.isNotEmpty()) composer.attach(draft) { attachmentFiles(resolver, shared.images) }
            }
        }
    }

    /** Forgets what this session holds about deleted agents, and closes their notifications. */
    private fun agentsRemoved(removed: List<String>) {
        positions.forget(removed)
        knownAgents.forget(removed)
        actions.forget(removed)
        notifications.dismiss(removed)
        scope.launch(Dispatchers.IO) { shortcuts.deleted(removed) }
    }

    fun close() {
        acceptSignInAddresses(false)
        images.play(null)
        scope.cancel()
    }
}
