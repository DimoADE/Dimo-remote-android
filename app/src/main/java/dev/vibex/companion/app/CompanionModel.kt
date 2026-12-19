package dev.vibex.companion.app

import android.app.Application
import android.content.Context
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.vibex.companion.AccountAuthErrors
import dev.vibex.companion.AccountAuthRequests
import dev.vibex.companion.AccountDesktop
import dev.vibex.companion.AccountDesktops
import dev.vibex.companion.AccountLinkException
import dev.vibex.companion.AccountLinkFailure
import dev.vibex.companion.AgentPlanUsage
import dev.vibex.companion.AuthRequiredException
import dev.vibex.companion.MobileDeviceConflictException
import dev.vibex.companion.CatalogAgent
import dev.vibex.companion.CatalogWorkspace
import dev.vibex.companion.CollabBotAvatarConfig
import dev.vibex.companion.CollabCard
import dev.vibex.companion.CollabCollectionItem
import dev.vibex.companion.CollabContactGroup
import dev.vibex.companion.CollabMemberConfig
import dev.vibex.companion.CollabMemoryView
import dev.vibex.companion.CollabMessagesPage
import dev.vibex.companion.CollabSidebarItem
import dev.vibex.companion.CollabSpaceMember
import dev.vibex.companion.CollabSpaceSummary
import dev.vibex.companion.CollabTeam
import dev.vibex.companion.CollaborationMessageItem
import dev.vibex.companion.CollaborationThreadSummary
import dev.vibex.companion.ConnectionState
import dev.vibex.companion.ConversationSummary
import dev.vibex.companion.ConversationView
import dev.vibex.companion.DiscoveredLanHost
import dev.vibex.companion.EventFold
import dev.vibex.companion.ExtensionCatalogItem
import dev.vibex.companion.HostApi
import dev.vibex.companion.ProviderInstanceItem
import dev.vibex.companion.EngineHandoffPreview
import dev.vibex.companion.SideChatMessage
import dev.vibex.companion.TimelineItem
import dev.vibex.companion.buildSideChatContext
import dev.vibex.companion.providerInstances
import dev.vibex.companion.previewEngineHandoff
import dev.vibex.companion.confirmEngineHandoff
import dev.vibex.companion.sideChatSend
import dev.vibex.companion.sideChatAbort
import dev.vibex.companion.HostOrigin
import dev.vibex.companion.KanbanSessionStatus
import dev.vibex.companion.KanbanSessionSummary
import dev.vibex.companion.OriginOrder
import dev.vibex.companion.PairingClient
import dev.vibex.companion.PairingCoordinator
import dev.vibex.companion.PairingInvitationParser
import dev.vibex.companion.PendingItem
import dev.vibex.companion.PlanUsageResponse
import dev.vibex.companion.ProjectUsageStatistics
import dev.vibex.companion.ReachabilityTarget
import dev.vibex.companion.SessionCatalog
import dev.vibex.companion.SubagentRoleItem
import dev.vibex.companion.TimelineSession
import dev.vibex.companion.UsageDateRange
import dev.vibex.companion.WorkspaceFileDiff
import dev.vibex.companion.agentPlanUsage
import dev.vibex.companion.applyCreateTimeSessionConfig
import dev.vibex.companion.collabAddMemberToSpace
import dev.vibex.companion.collabCancelSpaceTurn
import dev.vibex.companion.collabCollectionItems
import dev.vibex.companion.collabContactGroups
import dev.vibex.companion.collabCreateMember
import dev.vibex.companion.collabMarkRead
import dev.vibex.companion.collabMarkUnread
import dev.vibex.companion.collabMemberConfig
import dev.vibex.companion.collabMemoryView
import dev.vibex.companion.collabMessagesPage
import dev.vibex.companion.collabPostMessage
import dev.vibex.companion.collabReact
import dev.vibex.companion.collabResolveCard
import dev.vibex.companion.collabResolveSession
import dev.vibex.companion.collabSidebar
import dev.vibex.companion.collabSpaceMembers
import dev.vibex.companion.collabSpaces
import dev.vibex.companion.collabTeamsList
import dev.vibex.companion.deleteKanbanSession
import dev.vibex.companion.forkKanbanConversation
import dev.vibex.companion.kanbanAllSessions
import dev.vibex.companion.markKanbanSessionViewed
import dev.vibex.companion.projectUsageStatistics
import dev.vibex.companion.renameKanbanSession
import dev.vibex.companion.setKanbanSessionPinned
import dev.vibex.companion.updateKanbanSessionStatus
import dev.vibex.companion.app.data.CredentialStore
import dev.vibex.companion.app.data.HostProfile
import dev.vibex.companion.app.data.ModelPreferencesStore
import dev.vibex.companion.app.data.OfflineStore
import dev.vibex.companion.app.data.ProfileStore
import dev.vibex.companion.app.data.StoredReachability
import dev.vibex.companion.app.data.StoredState
import dev.vibex.companion.app.data.StreamDisplayPrefs
import dev.vibex.companion.app.data.VibeXAccountException
import dev.vibex.companion.app.data.VibeXAccountOverview
import dev.vibex.companion.app.data.VibeXAccountRepository
import dev.vibex.companion.app.data.VibeXDeviceLogin
import dev.vibex.companion.app.data.VibeXSyncableHostProfile
import android.content.Intent
import android.net.Uri
import java.time.Instant
import dev.vibex.companion.PendingQuestion
import dev.vibex.companion.PermissionAllowScope
import dev.vibex.companion.PermissionOption
import dev.vibex.companion.PermissionPrompt
import dev.vibex.companion.PlanTask
import dev.vibex.companion.QuestionAnswer
import dev.vibex.companion.QuestionChoice
import dev.vibex.companion.QuestionForm
import dev.vibex.companion.app.monitor.AttentionToastKind
import dev.vibex.companion.app.monitor.CompanionAttentionToast
import dev.vibex.companion.app.monitor.CompanionMonitorService
import dev.vibex.companion.app.monitor.SystemIslandOverlayController
import dev.vibex.companion.app.monitor.SystemNotificationAction
import dev.vibex.companion.app.monitor.SystemNotifier
import dev.vibex.companion.app.monitor.TaskLiveActivityState
import dev.vibex.companion.app.monitor.VibeXActivityPhase
import dev.vibex.companion.app.ui.theme.AppLanguage
import dev.vibex.companion.app.ui.theme.Appearance
import dev.vibex.companion.app.ui.theme.AccentChoice
import dev.vibex.companion.app.net.EventSocket
import dev.vibex.companion.app.net.OkHttpTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class CloudNodePreference {
    Auto,
    OfficialCloud,
    CustomNode,
}

data class UiState(
    val profiles: List<HostProfile> = emptyList(),
    val selectedHostId: String? = null,
    val connection: ConnectionState = ConnectionState.Offline,
    val activeOrigin: String? = null,
    val triedOrigins: List<String> = emptyList(),
    val conversations: List<ConversationSummary> = emptyList(),
    val query: String = "",
    val inbox: List<PendingItem> = emptyList(),
    val timeline: ConversationView? = null,
    val catalog: SessionCatalog? = null,
    val catalogLoading: Boolean = false,
    val conversationsLoading: Boolean = false,
    val selectedProjectId: String? = null,
    val projectQuery: String = "",
    val sinceDays: Int = 3,
    val error: String? = null,
    val notice: String? = null,
    val activeAttentionToast: CompanionAttentionToast? = null,
    val attentionActionBusy: Boolean = false,
    val attentionActionError: String? = null,
    val liveActivity: TaskLiveActivityState? = null,
    val pairing: Boolean = false,
    val monitor: Boolean = true,
    val appearance: Appearance = Appearance.System,
    val accent: AccentChoice = AccentChoice.Blue,
    val language: AppLanguage = AppLanguage.ZhHans,
    val confirmHighRiskApproval: Boolean = true,
    val muteForegroundNotifications: Boolean = true,
    val customRelayOrigin: String = "",
    val pendingQrNodeChoiceRaw: String? = null,
    val streamDisplay: StreamDisplayPrefs = StreamDisplayPrefs(),
    val hostVersion: String = "",
    val hostProtocol: String = "",
    val hostId: String = "",
    val hostCapabilities: List<String> = emptyList(),
    val collaborationThreads: List<CollaborationThreadSummary> = emptyList(),
    val collaborationLoading: Boolean = false,
    val selectedThread: CollaborationThreadSummary? = null,
    val collaborationMessages: List<CollaborationMessageItem> = emptyList(),
    val skillsCatalog: List<ExtensionCatalogItem> = emptyList(),
    val mcpCatalog: List<ExtensionCatalogItem> = emptyList(),
    val pluginsCatalog: List<ExtensionCatalogItem> = emptyList(),
    val subagentRoles: List<SubagentRoleItem> = emptyList(),
    val extensionsLoading: Boolean = false,
    val workspaceDiffs: List<WorkspaceFileDiff> = emptyList(),
    val diffsLoading: Boolean = false,
    val discoveredHosts: List<DiscoveredLanHost> = emptyList(),
    val discoveringHosts: Boolean = false,
    val lastConnectDurationMs: Long? = null,
    val realtimeRttMs: Long? = null,
    val transportPath: String = "LAN 直连",
    val connectionFailureReason: String? = null,
    val pendingConflictDeviceName: String? = null,
    val pendingCloudFallbackOrigin: String? = null,
    val pendingCloudFallbackHostName: String? = null,
    val autoConnect: Boolean = true,
    val accountSignedIn: Boolean = false,
    val accountOverview: VibeXAccountOverview? = null,
    val accountDesktops: List<AccountDesktop> = emptyList(),
    val accountSavedHosts: List<VibeXSyncableHostProfile> = emptyList(),
    val accountLoading: Boolean = false,
    val accountSyncingHosts: Boolean = false,
    val accountSigningIn: Boolean = false,
    val accountSendingCode: Boolean = false,
    val accountCodeSent: Boolean = false,
    val accountCodeResendAtMs: Long = 0L,
    val accountSigningOut: Boolean = false,
    val accountError: String? = null,
    val accountLoginRequested: Boolean = false,
    val desktopConnect: DesktopConnectSheet? = null,
    val connectedSasNotice: ConnectedSasNotice? = null,
    val isAutoConnectingInBackground: Boolean = false,
    val autoConnectingHostName: String? = null,
    val lanSasState: LanSasInlineState? = null,
    val collabUnreadCount: Int = 0,
    val manuallyCompletedSessionIds: Set<String> = emptySet(),
    val route: Route = Route.Conversations,
) {
    /** Signed out with nothing paired, or right after an explicit sign-out. */
    val showsLogin: Boolean
        get() = !accountSignedIn && (profiles.isEmpty() || accountLoginRequested)
}

enum class SettingsSection { Profile, Account, Connection, Extensions, Font, Notification, About }

sealed class Route {
    data object ManualPair : Route()
    data object Folders : Route()
    data object Conversations : Route()
    data object NewThread : Route()
    data object Status : Route()
    data object Collaboration : Route()
    data class Settings(val section: SettingsSection? = null) : Route()
    data class Timeline(val conversationId: String) : Route()
}

data class CollabDetailBundle(
    val members: List<CollabSpaceMember> = emptyList(),
    val leadMemberId: String = "",
    val memberConfig: CollabMemberConfig? = null,
    val memory: CollabMemoryView = CollabMemoryView(),
    val collection: List<CollabCollectionItem> = emptyList(),
)

private const val PREF_ACCOUNT_LOGIN_REQUESTED = "account_login_requested"
private const val PREF_MANUALLY_COMPLETED_SESSIONS = "vibex.manuallyCompletedSessionIDs"

/** The desktop revokes a phone when another phone connects, it signs out, or the user removes it. */
private const val REVOKED_FAILURE_REASON = "连接授权已失效"
private const val REVOKED_NOTICE = "电脑已收回本机的连接授权，请重新连接"

class CompanionModel(application: Application) : AndroidViewModel(application) {
    private val prefs = application.getSharedPreferences("vibex_companion_prefs", Context.MODE_PRIVATE)
    val modelPrefs = ModelPreferencesStore(application)
    private val profiles = ProfileStore(application)
    private val credentials = CredentialStore(application)
    private val offline = OfflineStore(application)
    private val accountRepo = VibeXAccountRepository(application)
    private var accountLoginPollJob: Job? = null
    private val transport = OkHttpTransport()
    private val api = HostApi(transport)
    private val pairingClient = PairingClient(transport)
    private val pairing = PairingCoordinator(pairingClient, api)
    private val socket = EventSocket()
    private val sessions = java.util.concurrent.ConcurrentHashMap<String, TimelineSession>()
    private val subscriptions = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val connectMutex = Mutex()
    @Volatile
    private var lastConnectSuccessMs: Long = 0L
    @Volatile
    private var lastPushedSavedHostsSignature: String? = null
    @Volatile
    private var rawAccountDesktops: List<AccountDesktop> = emptyList()
    private val removedAccountHostIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private var pingJob: Job? = null
    private var reconnectJob: Job? = null
    private var recoveringJob: Job? = null
    private var reconnectAttempt = 0
    private var socketDownSinceMs: Long? = null
    private var networkCallback: android.net.ConnectivityManager.NetworkCallback? = null
    private val connLog = dev.vibex.companion.ConnectionLog()

    private fun connLog(msg: String, warn: Boolean = false) {
        val line = "${_state.value.connection} $msg"
        connLog.add("${System.currentTimeMillis()} $line")
        if (warn) android.util.Log.w("VxConn", line) else android.util.Log.i("VxConn", line)
    }

    private fun isEmulator(): Boolean =
        Build.FINGERPRINT.contains("generic", ignoreCase = true)

    private fun isLanTransportAvailable(): Boolean {
        if (isEmulator()) return true
        val cm = getApplication<Application>()
            .getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
            ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_USB))
    }

    private fun migrateProfileOrigins(profile: HostProfile): HostProfile {
        val migratedLast = profile.lastSuccessOrigin?.let { PairingClient.migrateLegacyRelayOrigin(it) }
        val migratedReach = profile.reachability
            .map { it.copy(origin = PairingClient.migrateLegacyRelayOrigin(it.origin)) }
            .distinctBy { it.origin }
        val migratedName = when {
            profile.name.startsWith("VibeX (") -> profile.name.replaceFirst("VibeX (", "Dimo (")
            profile.name == "VibeX 电脑" -> "Dimo 电脑"
            profile.name == "VibeX 桌面端" || profile.name == "VibeX Desktop" ||
                profile.name.equals("Local Host", ignoreCase = true) -> "Dimo 桌面端"
            else -> profile.name
        }
        return if (migratedLast != profile.lastSuccessOrigin || migratedReach != profile.reachability || migratedName != profile.name) {
            profile.copy(
                name = migratedName,
                lastSuccessOrigin = migratedLast,
                reachability = migratedReach,
            )
        } else {
            profile
        }
    }

    private fun currentAccountRelayBase(overview: VibeXAccountOverview? = _state.value.accountOverview): String =
        AccountDesktops.relayBase(
            overview?.assignedRelayServer,
            VibeXAccountRepository.DEFAULT_OFFICIAL_RELAY_BASE,
        )

    private fun currentOnlineLanHostIds(hosts: List<DiscoveredLanHost> = _state.value.discoveredHosts): Set<String> =
        hosts.asSequence()
            .filter { !it.isCloudService }
            .mapNotNull { host ->
                AccountDesktops.rawHostId(host.hostId.orEmpty())
                    .lowercase(java.util.Locale.ROOT)
                    .takeIf { it.isNotEmpty() }
            }
            .toSet()

    private fun currentPairedHostIds(list: List<HostProfile> = _state.value.profiles): Set<String> =
        list.asSequence()
            .map { AccountDesktops.rawHostId(it.hostId).lowercase(java.util.Locale.ROOT) }
            .filter { it.isNotEmpty() && !AccountDesktops.isPlaceholderHostId(it) }
            .toSet()

    private fun filterAndDeduplicateAccountDesktops(
        source: List<AccountDesktop>,
        hosts: List<DiscoveredLanHost>,
        profileList: List<HostProfile>,
    ): List<AccountDesktop> {
        val lanIds = currentOnlineLanHostIds(hosts)
        val filtered = source.filter { desktop ->
            val key = AccountDesktops.rawHostId(desktop.hostId).lowercase(java.util.Locale.ROOT)
            if (desktop.cloudOnline || key in lanIds) {
                removedAccountHostIds.remove(key)
                true
            } else {
                key !in removedAccountHostIds
            }
        }
        return AccountDesktops.deduplicate(
            desktops = filtered,
            onlineLanHostIds = lanIds,
            pairedHostIds = currentPairedHostIds(profileList),
        )
    }

    /** Schedule one (and only one) backoff reconnect; resets via [markConnected]. */
    private fun scheduleReconnect(reason: String, immediate: Boolean = false) {
        if (selectedProfile() == null) return
        if (reconnectJob?.isActive == true) {
            if (!immediate || connectMutex.isLocked) return
            reconnectJob?.cancel()
        }
        val delayMs = if (immediate) 0L else dev.vibex.companion.ConnectionPolicy.backoffMs(reconnectAttempt, Math.random())
        connLog("reconnect scheduled in ${delayMs}ms attempt=$reconnectAttempt reason=$reason")
        reconnectJob = viewModelScope.launch {
            delay(delayMs)
            val profile = selectedProfile() ?: return@launch
            reconnectAttempt += 1
            connect(profile, force = true)
        }
    }

    private fun markConnected() {
        reconnectJob?.cancel()
        recoveringJob?.cancel()
        reconnectAttempt = 0
        socketDownSinceMs = null
        connLog("connected")
    }

    private fun registerNetworkCallback() {
        val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager ?: return
        val cb = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) {
                viewModelScope.launch {
                    if (_state.value.connection != ConnectionState.Online || socketDownSinceMs != null) {
                        connLog("network available -> immediate reconnect")
                        scheduleReconnect("network-change", immediate = true)
                    }
                }
            }
        }
        runCatching { cm.registerDefaultNetworkCallback(cb); networkCallback = cb }
    }

    override fun onCleared() {
        networkCallback?.let { cb ->
            runCatching {
                (getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager)
                    .unregisterNetworkCallback(cb)
            }
        }
        super.onCleared()
    }
    private var timelinePollJob: Job? = null
    private var connectPollJob: Job? = null
    private var lanSasPollJob: Job? = null
    private var autoReconnectJob: Job? = null
    private var noticeDismissJob: Job? = null
    private var sasNoticeDismissJob: Job? = null
    private var pendingConflictRetryAction: (() -> Unit)? = null
    private val declinedCloudFallbackHostIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val notifiedEventKeys = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val knownConversationIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val locallyCreatedConversationIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val wasRunningByConversation = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    private val initializedConversations = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val liveRunStartMsByConversation = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val livePeakProgressByConversation = java.util.concurrent.ConcurrentHashMap<String, Float>()
    private var liveActivityLingerJob: Job? = null
    @Volatile
    private var activeLiveConversationId: String? = null
    @Volatile
    private var didSeedKnownConversations: Boolean = false
    @Volatile
    private var didAttemptInitialAccountAutoConnect: Boolean = false
    @Volatile
    private var boostPollingUntil: Long = 0L

    private fun scheduleAutoDismissNotice(delayMs: Long = 2_800L) {
        noticeDismissJob?.cancel()
        noticeDismissJob = viewModelScope.launch {
            delay(delayMs)
            _state.update { it.copy(notice = null, error = null) }
        }
    }

    fun presentConnectedSasNotice(hostName: String, sasCode: String) {
        val code = sasCode.trim()
        if (code.isEmpty()) return
        val notice = ConnectedSasNotice(
            id = java.util.UUID.randomUUID().toString(),
            hostName = hostName.ifBlank { "电脑" },
            sasCode = code,
        )
        sasNoticeDismissJob?.cancel()
        _state.update { it.copy(connectedSasNotice = notice) }
        sasNoticeDismissJob = viewModelScope.launch {
            delay(4_500L)
            _state.update { current ->
                if (current.connectedSasNotice?.id == notice.id) current.copy(connectedSasNotice = null) else current
            }
        }
    }

    fun dismissConnectedSasNotice() {
        sasNoticeDismissJob?.cancel()
        sasNoticeDismissJob = null
        _state.update { it.copy(connectedSasNotice = null) }
    }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state

    init {
        registerNetworkCallback()
        val rawStored = profiles.load()
        val migratedProfiles = rawStored.profiles.map(::migrateProfileOrigins)
        val stored = if (migratedProfiles != rawStored.profiles) {
            rawStored.copy(profiles = migratedProfiles).also { profiles.save(it) }
        } else {
            rawStored
        }
        val savedAutoConnect = prefs.getBoolean("auto_connect", true)
        val savedManualDone = prefs.getStringSet(PREF_MANUALLY_COMPLETED_SESSIONS, emptySet())
            .orEmpty()
            .filter { it.isNotBlank() }
            .toSet()
        val selectedHostId = stored.selectedHostId ?: stored.profiles.firstOrNull()?.hostId
        val selected = stored.profiles.find { it.hostId == selectedHostId }
        val hasAccountToken = accountRepo.getToken() != null
        _state.value = UiState(
            profiles = stored.profiles,
            selectedHostId = selectedHostId,
            selectedProjectId = selected?.selectedProjectId,
            appearance = stored.appearance,
            accent = if (stored.accent == AccentChoice.Ink) AccentChoice.Blue else stored.accent,
            language = stored.language,
            confirmHighRiskApproval = stored.confirmHighRiskApproval,
            muteForegroundNotifications = stored.muteForegroundNotifications,
            customRelayOrigin = stored.customRelayOrigin,
            streamDisplay = stored.streamDisplay,
            autoConnect = savedAutoConnect,
            accountSignedIn = hasAccountToken,
            accountLoginRequested = prefs.getBoolean(PREF_ACCOUNT_LOGIN_REQUESTED, false),
            manuallyCompletedSessionIds = savedManualDone,
            route = Route.Conversations,
            connection = if (stored.profiles.isEmpty() || !savedAutoConnect) ConnectionState.Offline else ConnectionState.Connecting,
            connectionFailureReason = if (!savedAutoConnect && stored.profiles.isNotEmpty()) "自动连接已关闭" else null,
        )
        if (hasAccountToken) {
            refreshAccount()
        }
        if (stored.profiles.isNotEmpty() && savedAutoConnect) {
            connectSelected()
        } else {
            discoverHosts()
        }
        startAutoReconnectLoop()
        SystemIslandOverlayController.onDismissToast = { dismissAttentionToast() }
        SystemIslandOverlayController.onDismissIsland = { dismissLiveActivityOverlay() }
        SystemIslandOverlayController.onRespondPermission = { convId, permId, optId ->
            respondToastPermission(convId, permId, optId)
        }
        SystemIslandOverlayController.onRespondQuestion = { convId, question, choice, fallbackText ->
            respondToastQuestion(convId, question, choice, fallbackText)
        }
        SystemIslandOverlayController.onSendQuickReply = { toast, text ->
            sendToastQuickReply(toast, text)
        }
    }

    private fun syncSystemIslandOverlay() {
        val current = _state.value
        SystemIslandOverlayController.updateState(
            context = getApplication(),
            liveActivity = current.liveActivity,
            toast = current.activeAttentionToast,
            busy = current.attentionActionBusy,
            error = current.attentionActionError,
        )
    }

    private var isAppInForeground: Boolean = true

    fun onAppForegroundChanged(inForeground: Boolean) {
        isAppInForeground = inForeground
        if (inForeground) {
            if (_state.value.profiles.isNotEmpty() &&
                (_state.value.connection != ConnectionState.Online || socketDownSinceMs != null) &&
                _state.value.connection != ConnectionState.AuthRequired
            ) {
                connLog("foreground -> immediate reconnect")
                scheduleReconnect("foreground", immediate = true)
            }
            // If the live activity was only a temporary background standby pill, clear it on return
            val currentLive = _state.value.liveActivity
            if (currentLive != null && currentLive.stageTitle == "后台守护中") {
                _state.update { it.copy(liveActivity = null) }
            }
            syncSystemIslandOverlay()
            return
        }
        // Entering background (exited app to Home screen / other apps)
        if (_state.value.liveActivity == null) {
            val activeId = currentObservedConversationId() ?: _state.value.conversations.firstOrNull()?.id
            val session = activeId?.let { sessions[it] }
            if (session != null) {
                syncSessionAttentionAndLiveActivity(session, isFirstSnapshot = false)
            }
            if (_state.value.liveActivity == null && !activeId.isNullOrBlank()) {
                val summary = _state.value.conversations.find { it.id == activeId }
                val title = session?.title?.ifBlank { null }
                    ?: summary?.title?.ifBlank { null }
                    ?: "当前会话"
                val wsId = session?.workspaceId?.ifBlank { null }
                    ?: summary?.workspaceId.orEmpty()
                val project = resolveProjectName(wsId)
                val standby = TaskLiveActivityState(
                    conversationId = activeId,
                    projectName = project,
                    conversationTitle = title,
                    phase = VibeXActivityPhase.Thinking,
                    stageTitle = "后台守护中",
                    stageSubtitle = "Dimo 正在后台实时监听任务进展，点按返回会话",
                    progress = 0.18f,
                    completed = 0,
                    total = 0,
                    stepCount = session?.rows?.count { it.kind == "tool" } ?: 0,
                    isRunning = true,
                    startedAtMs = System.currentTimeMillis(),
                )
                _state.update { it.copy(liveActivity = standby) }
            }
        }
        syncSystemIslandOverlay()
    }

    fun setAutoConnect(enabled: Boolean) {
        prefs.edit().putBoolean("auto_connect", enabled).apply()
        _state.update { it.copy(autoConnect = enabled) }
        if (enabled && _state.value.profiles.isNotEmpty() && _state.value.connection != ConnectionState.Online) {
            connectSelected()
        }
    }

    fun confirmReplaceMobileDevice() {
        val retry = pendingConflictRetryAction
        pendingConflictRetryAction = null
        _state.update { it.copy(pendingConflictDeviceName = null) }
        retry?.invoke()
    }

    fun cancelReplaceMobileDevice() {
        pendingConflictRetryAction = null
        _state.update { state ->
            val sheet = state.desktopConnect?.let {
                if (it.stage is DesktopConnectStage.Connecting) it.copy(stage = DesktopConnectStage.Choosing) else it
            }
            state.copy(pendingConflictDeviceName = null, pairing = false, desktopConnect = sheet)
        }
    }

    fun confirmSwitchToCloudFallback() {
        val cloudOrigin = _state.value.pendingCloudFallbackOrigin ?: return
        val profile = selectedProfile() ?: return
        declinedCloudFallbackHostIds.remove(profile.hostId)
        _state.update {
            it.copy(
                pendingCloudFallbackOrigin = null,
                pendingCloudFallbackHostName = null,
            )
        }
        val updated = profile.copy(
            lastSuccessOrigin = cloudOrigin,
            reachability = (profile.reachability + StoredReachability(cloudOrigin, "published")).distinctBy { it.origin },
        )
        upsertProfile(updated, true)
        viewModelScope.launch {
            connect(updated, allowCloudSwitch = true)
        }
    }

    fun cancelSwitchToCloudFallback() {
        selectedProfile()?.let { declinedCloudFallbackHostIds.add(it.hostId) }
        _state.update {
            it.copy(
                pendingCloudFallbackOrigin = null,
                pendingCloudFallbackHostName = null,
            )
        }
    }

    private fun startAutoReconnectLoop() {
        autoReconnectJob?.cancel()
        autoReconnectJob = viewModelScope.launch {
            while (isActive) {
                delay(5_000)
                val current = _state.value
                val sheetStage = current.desktopConnect?.stage
                val accountConnectInFlight = sheetStage is DesktopConnectStage.Connecting ||
                    sheetStage is DesktopConnectStage.AwaitingApproval
                if (
                    current.profiles.isNotEmpty() &&
                    current.autoConnect &&
                    !accountConnectInFlight &&
                    reconnectJob?.isActive != true &&
                    !connectMutex.isLocked &&
                    (current.connection == ConnectionState.Offline ||
                        current.connection == ConnectionState.HostSleeping) &&
                    current.connectionFailureReason != REVOKED_FAILURE_REASON &&
                    current.pendingCloudFallbackOrigin == null
                ) {
                    scheduleReconnect("watchdog")
                }
                if (
                    sheetStage == DesktopConnectStage.Choosing &&
                    current.discoveredHosts.isEmpty() &&
                    !current.discoveringHosts &&
                    isLanTransportAvailable()
                ) {
                    discoverHosts()
                }
            }
        }
    }

    fun discoverHosts() {
        if (!isLanTransportAvailable()) {
            _state.update { current ->
                val deduped = if (rawAccountDesktops.isNotEmpty() || current.accountDesktops.isNotEmpty()) {
                    filterAndDeduplicateAccountDesktops(
                        source = rawAccountDesktops.ifEmpty { current.accountDesktops },
                        hosts = emptyList(),
                        profileList = current.profiles,
                    )
                } else {
                    current.accountDesktops
                }
                current.copy(
                    discoveredHosts = emptyList(),
                    discoveringHosts = false,
                    accountDesktops = deduped,
                )
            }
            return
        }
        if (_state.value.discoveringHosts) return
        val emulator = isEmulator()
        viewModelScope.launch {
            _state.update { it.copy(discoveringHosts = true) }
            val found = withContext(Dispatchers.IO) {
                runCatching { PairingClient.discoverLanHosts(includeEmulatorLoopback = emulator) }.getOrDefault(emptyList())
            }
            _state.update { current ->
                val deduped = if (rawAccountDesktops.isNotEmpty() || current.accountDesktops.isNotEmpty()) {
                    filterAndDeduplicateAccountDesktops(
                        source = rawAccountDesktops.ifEmpty { current.accountDesktops },
                        hosts = found,
                        profileList = current.profiles,
                    )
                } else {
                    current.accountDesktops
                }
                val nextSheet = current.desktopConnect?.let { sheet ->
                    if (sheet.selectedHostId != null && deduped.none { it.hostId == sheet.selectedHostId }) {
                        sheet.copy(selectedHostId = deduped.firstOrNull()?.hostId)
                    } else {
                        sheet
                    }
                }
                current.copy(
                    discoveredHosts = found,
                    discoveringHosts = false,
                    accountDesktops = deduped,
                    desktopConnect = nextSheet,
                )
            }
        }
    }

    /** Opens the「连接你的电脑」popup and refreshes the account's desktops and the LAN scan. */
    fun openDesktopConnect() {
        connectPollJob?.cancel()
        val signedIn = _state.value.accountSignedIn
        val initialStage = if (signedIn && _state.value.accountDesktops.isEmpty()) {
            DesktopConnectStage.Syncing
        } else {
            DesktopConnectStage.Choosing
        }
        val initialSelected = _state.value.accountDesktops.firstOrNull()?.hostId
        _state.update {
            it.copy(
                desktopConnect = DesktopConnectSheet(stage = initialStage, selectedHostId = initialSelected),
                isAutoConnectingInBackground = false,
                autoConnectingHostName = null,
            )
        }
        if (signedIn) {
            refreshAccount()
        }
        discoverHosts()
    }

    fun dismissDesktopConnect() {
        connectPollJob?.cancel()
        connectPollJob = null
        _state.update {
            it.copy(
                desktopConnect = null,
                isAutoConnectingInBackground = false,
                autoConnectingHostName = null,
            )
        }
    }

    fun selectAccountDesktop(hostId: String) {
        _state.update { state ->
            state.copy(desktopConnect = state.desktopConnect?.copy(selectedHostId = hostId, stage = DesktopConnectStage.Choosing))
        }
    }

    fun removeAccountDesktop(desktop: AccountDesktop) {
        val rawId = AccountDesktops.rawHostId(desktop.hostId)
        val normalizedId = rawId.lowercase(java.util.Locale.ROOT)
        removedAccountHostIds.add(normalizedId)
        rawAccountDesktops = rawAccountDesktops.filterNot {
            AccountDesktops.rawHostId(it.hostId).equals(rawId, ignoreCase = true)
        }
        _state.update { current ->
            val remaining = current.accountDesktops.filterNot {
                AccountDesktops.rawHostId(it.hostId).equals(rawId, ignoreCase = true)
            }
            val nextSheet = current.desktopConnect?.let { sheet ->
                val nextSelected = if (sheet.selectedHostId == null || remaining.none { it.hostId == sheet.selectedHostId }) {
                    remaining.firstOrNull()?.hostId
                } else {
                    sheet.selectedHostId
                }
                sheet.copy(selectedHostId = nextSelected)
            }
            current.copy(
                accountDesktops = remaining,
                desktopConnect = nextSheet,
            )
        }
        viewModelScope.launch {
            accountRepo.deleteHostConfig(rawId)
        }
    }

    fun retryDesktopConnect() {
        val stage = _state.value.desktopConnect?.stage as? DesktopConnectStage.Failed ?: return
        val target = stage.retryTarget
        if (target == null) openDesktopConnect() else connectDesktopTarget(target)
    }

    /** LAN origin of an account desktop when the current Wi-Fi scan found it. */
    fun lanOriginFor(desktop: AccountDesktop): String? =
        _state.value.discoveredHosts.firstOrNull {
            !it.isCloudService && AccountDesktops.rawHostId(it.hostId.orEmpty()).equals(desktop.hostId, ignoreCase = true)
        }?.origin

    fun connectSelectedAccountDesktop() {
        val current = _state.value
        val hostId = current.desktopConnect?.selectedHostId ?: current.accountDesktops.firstOrNull()?.hostId
        val desktop = current.accountDesktops.firstOrNull { it.hostId == hostId } ?: current.accountDesktops.firstOrNull() ?: return
        connectDesktopTarget(DesktopConnectTarget.Account(desktop))
    }

    fun connectLanHostInSheet(host: DiscoveredLanHost) {
        connectDesktopTarget(DesktopConnectTarget.Lan(host))
    }

    fun connectDesktopTarget(
        target: DesktopConnectTarget,
        replaceExistingMobile: Boolean = false,
        silentUntilNeeded: Boolean = false,
    ) {
        fun setStage(stage: DesktopConnectStage) {
            _state.update { current ->
                val baseSheet = current.desktopConnect ?: DesktopConnectSheet(
                    selectedHostId = (target as? DesktopConnectTarget.Account)?.desktop?.hostId
                        ?: current.accountDesktops.firstOrNull()?.hostId,
                )
                current.copy(
                    desktopConnect = baseSheet.copy(stage = stage),
                    isAutoConnectingInBackground = false,
                    autoConnectingHostName = null,
                )
            }
        }

        connectPollJob?.cancel()
        connectPollJob = viewModelScope.launch {
            if (silentUntilNeeded) {
                _state.update {
                    it.copy(
                        isAutoConnectingInBackground = true,
                        autoConnectingHostName = target.displayName,
                    )
                }
            } else {
                setStage(DesktopConnectStage.Connecting(target))
            }

            val candidates = mutableListOf<Pair<HostOrigin, String>>()
            when (target) {
                is DesktopConnectTarget.Account -> {
                    val desktop = target.desktop
                    if (isLanTransportAvailable()) {
                        var lanUrl = lanOriginFor(desktop)
                        if (lanUrl == null) {
                            val emulator = isEmulator()
                            val scanned = withContext(Dispatchers.IO) {
                                runCatching { PairingClient.discoverLanHosts(includeEmulatorLoopback = emulator) }
                                    .getOrDefault(emptyList())
                            }
                            if (scanned.isNotEmpty()) {
                                _state.update { current ->
                                    val deduped = if (rawAccountDesktops.isNotEmpty() || current.accountDesktops.isNotEmpty()) {
                                        filterAndDeduplicateAccountDesktops(
                                            source = rawAccountDesktops.ifEmpty { current.accountDesktops },
                                            hosts = scanned,
                                            profileList = current.profiles,
                                        )
                                    } else {
                                        current.accountDesktops
                                    }
                                    current.copy(discoveredHosts = scanned, accountDesktops = deduped)
                                }
                                lanUrl = scanned.firstOrNull {
                                    !it.isCloudService && AccountDesktops.rawHostId(it.hostId.orEmpty()).equals(desktop.hostId, ignoreCase = true)
                                }?.origin
                            }
                        }
                        lanUrl?.let { url ->
                            runCatching { HostOrigin.parse(url) }.getOrNull()?.let { candidates += it to "lan" }
                        }
                    }
                    val current = _state.value
                    val canUseCloud = current.accountOverview?.canUseCloudRelay ?: true
                    if (canUseCloud) {
                        val cloudUrl = AccountDesktops.tenantOrigin(
                            AccountDesktops.relayBase(
                                current.accountOverview?.assignedRelayServer,
                                PairingClient.DEFAULT_OFFICIAL_RELAY_BASE,
                            ),
                            desktop.hostId,
                        )
                        runCatching { HostOrigin.parse(cloudUrl) }.getOrNull()?.let { origin ->
                            PairingClient.rememberRelayBase(origin.value)
                            candidates += origin to "published"
                        }
                    }
                }
                is DesktopConnectTarget.Lan -> {
                    val kind = if (target.host.isCloudService) "published" else "lan"
                    runCatching { HostOrigin.parse(target.host.origin) }.getOrNull()?.let {
                        candidates += it to kind
                    }
                }
            }

            if (candidates.isEmpty()) {
                if (silentUntilNeeded) {
                    _state.update { it.copy(isAutoConnectingInBackground = false, autoConnectingHostName = null) }
                } else {
                    setStage(DesktopConnectStage.Failed("当前不在同一 Wi-Fi，且账号未开通云服务", target))
                }
                return@launch
            }

            // 1. Try existing synced/local credential fast-path if available
            if (target is DesktopConnectTarget.Account) {
                val desktop = target.desktop
                val current = _state.value
                val saved = current.accountSavedHosts.firstOrNull {
                    AccountDesktops.rawHostId(it.hostId) == desktop.hostId && it.accessToken.isNotBlank()
                }
                if (saved != null) {
                    val existing = current.profiles.firstOrNull { AccountDesktops.rawHostId(it.hostId) == desktop.hostId }
                    val hostId = existing?.hostId ?: desktop.hostId
                    credentials.put(hostId, saved.accessToken)
                    val primary = candidates.first()
                    val base = existing ?: HostProfile(
                        hostId = hostId,
                        name = desktop.displayName,
                        deviceId = saved.deviceId.ifBlank { saved.profileId },
                        reachability = emptyList(),
                        lastSuccessOrigin = null,
                        lastSyncAt = System.currentTimeMillis(),
                    )
                    val mergedReach = (candidates.map { StoredReachability(it.first.value, it.second) } + base.reachability)
                        .distinctBy { it.origin }
                    val profile = base.copy(
                        reachability = mergedReach,
                        lastSuccessOrigin = primary.first.value,
                    )
                    upsertProfile(profile, selected = true)
                    connect(profile, allowCloudSwitch = candidates.any { it.second == "published" })
                    val revoked = _state.value.profiles.none { it.hostId == hostId }
                    if (!revoked) {
                        if (_state.value.connection == ConnectionState.Online) {
                            _state.update {
                                it.copy(
                                    desktopConnect = null,
                                    isAutoConnectingInBackground = false,
                                    autoConnectingHostName = null,
                                )
                            }
                            return@launch
                        }
                        if (silentUntilNeeded) {
                            _state.update { it.copy(isAutoConnectingInBackground = false, autoConnectingHostName = null) }
                        } else {
                            setStage(DesktopConnectStage.Failed(_state.value.connectionFailureReason ?: "电脑离线", target))
                        }
                        return@launch
                    }
                    _state.update {
                        it.copy(
                            error = null,
                            connectionFailureReason = null,
                            accountSavedHosts = it.accountSavedHosts - saved,
                        )
                    }
                }
            }

            // 2. Request connect (with optional same-account JWT for zero-click auto-approval)
            val accountToken = accountRepo.getToken()
            var lastFailure: Throwable? = null
            var chosenOrigin: HostOrigin? = null
            var chosenKind = "lan"
            var requestedResult: dev.vibex.companion.DeviceConnectRequestResult? = null

            for ((origin, kind) in candidates) {
                val attempt = withContext(Dispatchers.IO) {
                    runCatching {
                        pairingClient.requestConnect(
                            origin = origin,
                            deviceName = Build.MODEL.ifBlank { "Android Companion" },
                            replaceExistingMobile = replaceExistingMobile,
                            accountToken = accountToken,
                        )
                    }
                }
                val ok = attempt.getOrNull()
                if (ok != null) {
                    chosenOrigin = origin
                    chosenKind = kind
                    requestedResult = ok
                    break
                }
                val err = attempt.exceptionOrNull()
                if (err is MobileDeviceConflictException) {
                    _state.update { it.copy(isAutoConnectingInBackground = false, autoConnectingHostName = null) }
                    pendingConflictRetryAction = {
                        connectDesktopTarget(target, replaceExistingMobile = true, silentUntilNeeded = false)
                    }
                    _state.update { it.copy(pendingConflictDeviceName = err.existingDeviceName) }
                    return@launch
                }
                if (err is AccountLinkException && err.failure == AccountLinkFailure.AccountTokenInvalid) {
                    _state.update { it.copy(isAutoConnectingInBackground = false, autoConnectingHostName = null) }
                    signOutAccount()
                    return@launch
                }
                // If account verification mismatched/signed out on LAN, retry without accountToken so manual 4-digit SAS works
                if (err is AccountLinkException && (
                        err.failure == AccountLinkFailure.AccountMismatch ||
                            err.failure == AccountLinkFailure.HostAccountSignedOut ||
                            err.failure == AccountLinkFailure.VerificationUnavailable
                        )
                ) {
                    val unauthAttempt = withContext(Dispatchers.IO) {
                        runCatching {
                            pairingClient.requestConnect(
                                origin = origin,
                                deviceName = Build.MODEL.ifBlank { "Android Companion" },
                                replaceExistingMobile = replaceExistingMobile,
                                accountToken = null,
                            )
                        }
                    }
                    val unauthOk = unauthAttempt.getOrNull()
                    if (unauthOk != null) {
                        chosenOrigin = origin
                        chosenKind = kind
                        requestedResult = unauthOk
                        break
                    }
                }
                lastFailure = err
            }

            val origin = chosenOrigin
            val requested = requestedResult
            if (origin == null || requested == null) {
                if (silentUntilNeeded) {
                    _state.update { it.copy(isAutoConnectingInBackground = false, autoConnectingHostName = null) }
                } else {
                    val msg = lastFailure?.let(::desktopConnectErrorMessage) ?: "无法连接到电脑，请确认电脑端在线"
                    setStage(DesktopConnectStage.Failed(msg, target))
                }
                return@launch
            }

            suspend fun adoptApprovedConnection(
                cred: dev.vibex.remote.v1.DeviceCredential,
                rawHostId: String,
                rawHostName: String?,
                sasCode: String,
            ) {
                val resolvedHostId = rawHostId.ifBlank { target.hostId.orEmpty() }.ifBlank { "host:${origin.value.hashCode()}" }
                credentials.put(resolvedHostId, cred.access_token)
                val allReach = (
                    listOf(StoredReachability(origin.value, chosenKind)) +
                        candidates.map { StoredReachability(it.first.value, it.second) }
                    ).distinctBy { it.origin }
                val profile = HostProfile(
                    hostId = resolvedHostId,
                    name = rawHostName?.takeUnless { AccountDesktops.isGenericHostName(it) } ?: target.displayName,
                    deviceId = cred.device_id,
                    reachability = allReach,
                    lastSuccessOrigin = origin.value,
                    lastSyncAt = System.currentTimeMillis(),
                    selectedProjectId = null,
                )
                upsertProfile(profile, selected = true)
                setAccountLoginRequested(false)
                _state.update {
                    it.copy(
                        desktopConnect = null,
                        isAutoConnectingInBackground = false,
                        autoConnectingHostName = null,
                        lanSasState = null,
                        route = if (it.route == Route.ManualPair) Route.Conversations else it.route,
                    )
                }
                presentConnectedSasNotice(profile.name, sasCode)
                SystemNotifier.notifyStatus(getApplication(), "已连接电脑", "${profile.name} · 连接码 $sasCode")
                connect(profile, allowCloudSwitch = candidates.any { it.second == "published" })
                if (_state.value.connection != ConnectionState.Online && !silentUntilNeeded) {
                    setStage(DesktopConnectStage.Failed(_state.value.connectionFailureReason ?: "电脑离线", target))
                }
            }

            // Same-account auto-approved in 0ms!
            if (requested.status == "approved" && requested.credential != null) {
                adoptApprovedConnection(
                    cred = requested.credential!!,
                    rawHostId = requested.hostId,
                    rawHostName = requested.hostName,
                    sasCode = requested.sasCode,
                )
                return@launch
            }

            // Manual approval required on desktop: show 4-digit SAS code
            val displayHost = requested.hostName?.takeUnless { AccountDesktops.isGenericHostName(it) } ?: target.displayName
            setStage(DesktopConnectStage.AwaitingApproval(target, requested.sasCode, displayHost))

            while (isActive) {
                delay(1_200)
                val poll = withContext(Dispatchers.IO) {
                    runCatching { pairingClient.pollConnect(origin, requested.requestId) }.getOrNull()
                } ?: continue
                when (poll.status) {
                    "approved" -> {
                        val cred = poll.credential ?: continue
                        adoptApprovedConnection(
                            cred = cred,
                            rawHostId = poll.hostId,
                            rawHostName = poll.hostName ?: requested.hostName,
                            sasCode = poll.sasCode.ifBlank { requested.sasCode },
                        )
                        return@launch
                    }
                    "rejected" -> {
                        setStage(DesktopConnectStage.Failed(DESKTOP_APPROVAL_REJECTED, target))
                        return@launch
                    }
                    "expired" -> {
                        setStage(DesktopConnectStage.Failed(DESKTOP_APPROVAL_EXPIRED, target))
                        return@launch
                    }
                }
            }
        }
    }

    fun connectLanHostInline(host: DiscoveredLanHost, replaceExistingMobile: Boolean = false) {
        lanSasPollJob?.cancel()
        lanSasPollJob = viewModelScope.launch {
            _state.update { it.copy(lanSasState = LanSasInlineState.Connecting(host), error = null) }
            val origin = runCatching { HostOrigin.parse(host.origin) }.getOrNull()
            if (origin == null) {
                _state.update { it.copy(lanSasState = null, error = "无效的电脑地址") }
                return@launch
            }
            val accountToken = accountRepo.getToken()
            val requested = withContext(Dispatchers.IO) {
                val primary = runCatching {
                    pairingClient.requestConnect(
                        origin = origin,
                        deviceName = Build.MODEL.ifBlank { "Android Companion" },
                        replaceExistingMobile = replaceExistingMobile,
                        accountToken = accountToken,
                    )
                }
                if (primary.isSuccess) {
                    primary
                } else {
                    val err = primary.exceptionOrNull()
                    if (accountToken != null && err is AccountLinkException) {
                        runCatching {
                            pairingClient.requestConnect(
                                origin = origin,
                                deviceName = Build.MODEL.ifBlank { "Android Companion" },
                                replaceExistingMobile = replaceExistingMobile,
                                accountToken = null,
                            )
                        }
                    } else {
                        primary
                    }
                }
            }.getOrElse { err ->
                _state.update { it.copy(lanSasState = null) }
                if (err is MobileDeviceConflictException) {
                    pendingConflictRetryAction = { connectLanHostInline(host, replaceExistingMobile = true) }
                    _state.update { it.copy(pendingConflictDeviceName = err.existingDeviceName) }
                } else {
                    fail(err)
                }
                return@launch
            }

            suspend fun finishInlineApproved(
                cred: dev.vibex.remote.v1.DeviceCredential,
                rawHostId: String,
                rawHostName: String?,
                sasCode: String,
            ) {
                val resolvedHostId = rawHostId.ifBlank { host.hostId.orEmpty() }.ifBlank { "host:${origin.value.hashCode()}" }
                credentials.put(resolvedHostId, cred.access_token)
                val kind = if (host.isCloudService) "published" else "lan"
                val profile = HostProfile(
                    hostId = resolvedHostId,
                    name = rawHostName?.ifBlank { null } ?: host.displayName,
                    deviceId = cred.device_id,
                    reachability = listOf(StoredReachability(origin.value, kind)),
                    lastSuccessOrigin = origin.value,
                    lastSyncAt = System.currentTimeMillis(),
                    selectedProjectId = null,
                )
                upsertProfile(profile, selected = true)
                setAccountLoginRequested(false)
                _state.update { it.copy(lanSasState = null, route = Route.Conversations, error = null) }
                presentConnectedSasNotice(profile.name, sasCode)
                connect(profile, allowCloudSwitch = host.isCloudService)
            }

            if (requested.status == "approved" && requested.credential != null) {
                finishInlineApproved(
                    cred = requested.credential!!,
                    rawHostId = requested.hostId,
                    rawHostName = requested.hostName,
                    sasCode = requested.sasCode,
                )
                return@launch
            }

            val hostLabel = requested.hostName?.ifBlank { null } ?: host.displayName
            _state.update {
                it.copy(lanSasState = LanSasInlineState.AwaitingApproval(host, requested.sasCode, hostLabel))
            }
            while (isActive) {
                delay(1_200)
                val poll = withContext(Dispatchers.IO) {
                    runCatching { pairingClient.pollConnect(origin, requested.requestId) }.getOrNull()
                } ?: continue
                when (poll.status) {
                    "approved" -> {
                        val cred = poll.credential ?: continue
                        finishInlineApproved(
                            cred = cred,
                            rawHostId = poll.hostId,
                            rawHostName = poll.hostName ?: requested.hostName,
                            sasCode = poll.sasCode.ifBlank { requested.sasCode },
                        )
                        return@launch
                    }
                    "rejected" -> {
                        _state.update { it.copy(lanSasState = null, error = DESKTOP_APPROVAL_REJECTED) }
                        return@launch
                    }
                    "expired" -> {
                        _state.update { it.copy(lanSasState = null, error = DESKTOP_APPROVAL_EXPIRED) }
                        return@launch
                    }
                }
            }
        }
    }

    fun cancelLanHostInline() {
        lanSasPollJob?.cancel()
        lanSasPollJob = null
        _state.update { it.copy(lanSasState = null) }
    }


    fun selectProject(projectId: String) {
        val profile = selectedProfile()?.copy(selectedProjectId = projectId) ?: return
        upsertProfile(profile, selected = true)
        _state.update { it.copy(selectedProjectId = projectId, route = Route.Conversations) }
        viewModelScope.launch { runCatching { loadConversations() }.onFailure { fail(it) } }
    }

    fun selectProjectInPlace(projectId: String?) {
        val profile = selectedProfile()?.copy(selectedProjectId = projectId) ?: return
        upsertProfile(profile, selected = true)
        _state.update { it.copy(selectedProjectId = projectId) }
        viewModelScope.launch { runCatching { loadConversations() }.onFailure { fail(it) } }
    }

    fun loadCatalogSilent() {
        viewModelScope.launch {
            runCatching { fetchCatalog() }.onFailure { fail(it) }
        }
    }

    fun query(value: String) = _state.update { it.copy(query = value) }

    fun queryProject(value: String) = _state.update { it.copy(projectQuery = value) }

    fun setSinceDays(days: Int) {
        _state.update { it.copy(sinceDays = days.coerceIn(1, 90)) }
        refreshConversations()
    }

    fun refreshCurrent() {
        loadCatalogSilent()
        refreshConversations()
    }

    fun go(route: Route) = _state.update { it.copy(route = route, error = null) }

    fun dismissNotice() {
        noticeDismissJob?.cancel()
        _state.update { it.copy(notice = null, error = null) }
    }

    fun clearOfflineCache() {
        offline.clear()
        _state.update { it.copy(notice = "已清除本机缓存") }
        scheduleAutoDismissNotice(2_500L)
    }

    fun setMonitor(enabled: Boolean) {
        _state.update { it.copy(monitor = enabled) }
    }

    fun setAppearance(appearance: Appearance) {
        _state.update { it.copy(appearance = appearance) }
        persist { it.copy(appearance = appearance) }
    }

    fun setLanguage(language: AppLanguage) {
        _state.update { it.copy(language = language) }
        persist { it.copy(language = language) }
    }

    fun setConfirmHighRiskApproval(enabled: Boolean) {
        _state.update { it.copy(confirmHighRiskApproval = enabled) }
        persist { it.copy(confirmHighRiskApproval = enabled) }
    }

    fun setMuteForegroundNotifications(enabled: Boolean) {
        _state.update { it.copy(muteForegroundNotifications = enabled) }
        persist { it.copy(muteForegroundNotifications = enabled) }
    }

    fun setCustomRelayOrigin(raw: String) {
        val normalized = normalizeCustomRelayOrigin(raw)
        _state.update { it.copy(customRelayOrigin = normalized) }
        persist { it.copy(customRelayOrigin = normalized) }
    }

    private fun normalizeCustomRelayOrigin(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) return ""
        return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }

    private fun notifyAlertIfAllowed(
        notificationKey: String,
        title: String,
        body: String,
        conversationId: String? = null,
        actions: List<SystemNotificationAction> = emptyList(),
    ) {
        if (isAppInForeground && _state.value.muteForegroundNotifications) {
            return
        }
        SystemNotifier.notifyAlert(
            context = getApplication(),
            notificationKey = notificationKey,
            title = title,
            body = body,
            conversationId = conversationId,
            actions = actions,
        )
    }

    fun setAccent(accent: AccentChoice) {
        _state.update { it.copy(accent = accent) }
        persist { it.copy(accent = accent) }
    }

    fun setStreamDisplay(prefs: StreamDisplayPrefs) {
        _state.update { it.copy(streamDisplay = prefs) }
        persist { it.copy(streamDisplay = prefs) }
    }

    fun connectSelected() {
        val profile = selectedProfile() ?: return
        viewModelScope.launch { connect(profile) }
    }

    fun selectHost(hostId: String) {
        val same = hostId == _state.value.selectedHostId
        val online = _state.value.connection == ConnectionState.Online
        persist { it.copy(selectedHostId = hostId) }
        val selectedProject = _state.value.profiles.find { it.hostId == hostId }?.selectedProjectId
        _state.update {
            it.copy(
                selectedHostId = hostId,
                selectedProjectId = selectedProject,
                route = if (same) it.route else Route.Folders,
                conversations = if (same) it.conversations else emptyList(),
            )
        }
        if (!(same && online)) {
            connectSelected()
        }
    }

    fun pairFromRaw(
        raw: String,
        replaceExistingMobile: Boolean = false,
        nodePreference: CloudNodePreference? = null,
    ) {
        val hasCustomNode = _state.value.customRelayOrigin.isNotBlank()
        val canChooseCloud = hasCustomNode && _state.value.accountSignedIn
        if (nodePreference == null && canChooseCloud) {
            _state.update { it.copy(pendingQrNodeChoiceRaw = raw) }
            return
        }
        val effectivePreference = nodePreference ?: CloudNodePreference.Auto
        viewModelScope.launch {
            _state.update { it.copy(pairing = true, error = null, pendingQrNodeChoiceRaw = null) }
            runCatching {
                val parsed = PairingInvitationParser.parse(raw)
                val invitation = applyNodePreference(parsed, effectivePreference)
                redeemOrMerge(invitation, replaceExistingMobile = replaceExistingMobile)
            }.onFailure { err ->
                if (err is MobileDeviceConflictException) {
                    pendingConflictRetryAction = {
                        pairFromRaw(raw, replaceExistingMobile = true, nodePreference = effectivePreference)
                    }
                    _state.update {
                        it.copy(
                            pairing = false,
                            pendingConflictDeviceName = err.existingDeviceName,
                            error = null,
                        )
                    }
                    return@launch
                }
                fail(err)
            }
            _state.update { it.copy(pairing = false) }
        }
    }

    fun confirmPendingNodeChoice(preference: CloudNodePreference) {
        val raw = _state.value.pendingQrNodeChoiceRaw ?: return
        _state.update { it.copy(pendingQrNodeChoiceRaw = null) }
        pairFromRaw(raw, replaceExistingMobile = false, nodePreference = preference)
    }

    fun cancelPendingNodeChoice() {
        _state.update { it.copy(pendingQrNodeChoiceRaw = null) }
    }

    private fun applyNodePreference(
        invitation: dev.vibex.companion.PairingInvitation,
        preference: CloudNodePreference,
    ): dev.vibex.companion.PairingInvitation {
        val customBase = normalizeCustomRelayOrigin(_state.value.customRelayOrigin)
        if (preference != CloudNodePreference.CustomNode || customBase.isEmpty()) {
            return invitation
        }
        val customUrl = when {
            customBase.contains("/t/") -> customBase
            !invitation.hostId.isNullOrBlank() -> "$customBase/t/${invitation.hostId}"
            else -> customBase
        }
        val customTarget = runCatching {
            ReachabilityTarget(HostOrigin.parse(customUrl), "published")
        }.getOrNull() ?: return invitation
        val filtered = invitation.reachability.filterNot {
            it.origin.value.contains("dimo-ai.com") || it.origin.value.contains("vibex.xforever.xin")
        }
        return invitation.copy(
            reachability = listOf(customTarget) + filtered.filterNot { it.origin.value == customTarget.origin.value },
        )
    }

    fun pairManual(origin: String, token: String, replaceExistingMobile: Boolean = false) {
        viewModelScope.launch {
            _state.update { it.copy(pairing = true, error = null) }
            runCatching {
                val rawToken = token.trim()
                if (rawToken.startsWith("vibex-pairing:") || rawToken.startsWith("dimo-pairing:") || rawToken.startsWith("{")) {
                    redeemOrMerge(
                        PairingInvitationParser.parse(rawToken),
                        replaceExistingMobile = replaceExistingMobile,
                    )
                } else {
                    val candidates = LinkedHashSet<String>()
                    val trimmedOrigin = origin.trim()
                    if (trimmedOrigin.isNotEmpty()) {
                        candidates.add(PairingClient.migrateLegacyRelayOrigin(trimmedOrigin))
                    }
                    val knownOrigins = _state.value.profiles.mapNotNull { it.lastSuccessOrigin }.map(PairingClient::migrateLegacyRelayOrigin)
                    val codeRendezvous = withContext(Dispatchers.IO) {
                        runCatching {
                            PairingClient.resolvePairingCodeRendezvous(rawToken, knownOrigins = knownOrigins)
                        }.getOrDefault(emptyList())
                    }
                    candidates.addAll(codeRendezvous.map(PairingClient::migrateLegacyRelayOrigin))
                    val lanAvailable = isLanTransportAvailable()
                    if (lanAvailable) {
                        _state.value.discoveredHosts.forEach { candidates.add(it.origin) }
                        if (codeRendezvous.isEmpty() && trimmedOrigin.isEmpty()) {
                            val emulator = isEmulator()
                            val autoFound = withContext(Dispatchers.IO) {
                                runCatching { PairingClient.discoverLanHosts(includeEmulatorLoopback = emulator) }.getOrDefault(emptyList())
                            }
                            if (_state.value.discoveredHosts.isEmpty() && autoFound.isNotEmpty()) {
                                _state.update { it.copy(discoveredHosts = autoFound) }
                            }
                            autoFound.forEach { candidates.add(it.origin) }
                        }
                    }
                    _state.value.activeOrigin?.takeIf { it.isNotBlank() }?.let { candidates.add(PairingClient.migrateLegacyRelayOrigin(it)) }
                    knownOrigins.forEach { candidates.add(it) }
                    val reachability = candidates.mapNotNull { url ->
                        runCatching { ReachabilityTarget(HostOrigin.parse(url), "manual") }.getOrNull()
                    }
                    if (reachability.isEmpty()) {
                        throw IllegalStateException("未发现在线电脑，请先确认电脑端在线")
                    }
                    val invitation = dev.vibex.companion.PairingInvitation(
                        hostId = null,
                        preset = "companion",
                        expiresAt = null,
                        pairingId = null,
                        pairingToken = rawToken.uppercase(),
                        reachability = reachability,
                    )
                    redeemOrMerge(invitation, replaceExistingMobile = replaceExistingMobile)
                }
            }.onFailure { err ->
                if (err is MobileDeviceConflictException) {
                    pendingConflictRetryAction = {
                        pairManual(origin, token, replaceExistingMobile = true)
                    }
                    _state.update {
                        it.copy(
                            pairing = false,
                            pendingConflictDeviceName = err.existingDeviceName,
                            error = null,
                        )
                    }
                    return@launch
                }
                fail(err)
            }
            _state.update { it.copy(pairing = false) }
        }
    }

    fun forgetSelected() {
        val profile = selectedProfile() ?: return
        viewModelScope.launch {
            val token = credentials.get(profile.hostId)
            val origin = profile.lastSuccessOrigin ?: profile.reachability.firstOrNull()?.origin
            if (!token.isNullOrBlank() && !origin.isNullOrBlank()) {
                runCatching {
                    withContext(Dispatchers.IO) {
                        api.revoke(HostOrigin.parse(origin), token, profile.deviceId)
                    }
                }
            }
            credentials.remove(profile.hostId)
            val remaining = _state.value.profiles.filterNot { it.hostId == profile.hostId }
            persist { it.copy(selectedHostId = remaining.firstOrNull()?.hostId, profiles = remaining) }
            if (_state.value.accountSignedIn) {
                lastPushedSavedHostsSignature = null
                runCatching {
                    accountRepo.deleteSavedHost(
                        profileId = profile.deviceId.ifBlank { profile.hostId },
                        hostId = AccountDesktops.rawHostId(profile.hostId).ifBlank { profile.hostId },
                        origin = origin.orEmpty(),
                    )
                }
            }
            socket.close()
            _state.update {
                it.copy(
                    profiles = remaining,
                    selectedHostId = remaining.firstOrNull()?.hostId,
                    route = if (remaining.isEmpty()) Route.Conversations else Route.Folders,
                    conversations = emptyList(),
                    timeline = null,
                    inbox = emptyList(),
                    connection = if (remaining.isEmpty()) ConnectionState.Offline else ConnectionState.Connecting,
                )
            }
            if (remaining.isNotEmpty()) connectSelected()
        }
    }

    fun openNewChatLanding() {
        timelinePollJob?.cancel()
        _state.update { it.copy(route = Route.NewThread, timeline = null) }
    }

    private var activeInlineConversationId: String? = null

    private fun currentObservedConversationId(): String? =
        (_state.value.route as? Route.Timeline)?.conversationId ?: activeInlineConversationId

    fun openConversation(id: String) {
        activeInlineConversationId = null
        _state.update { it.copy(route = Route.Timeline(id), timeline = sessions[id]?.snapshot()) }
        viewModelScope.launch { attachConversation(id) }
        startTimelinePoller(id)
    }

    fun openInlineConversation(id: String) {
        activeInlineConversationId = id
        _state.update { it.copy(timeline = sessions[id]?.snapshot()) }
        viewModelScope.launch { attachConversation(id) }
        startTimelinePoller(id)
    }

    fun closeInlineConversation() {
        val wasInline = activeInlineConversationId
        activeInlineConversationId = null
        if ((_state.value.route as? Route.Timeline)?.conversationId == null && wasInline != null) {
            timelinePollJob?.cancel()
            _state.update { it.copy(timeline = null) }
        }
    }

    private fun startTimelinePoller(id: String) {
        timelinePollJob?.cancel()
        timelinePollJob = viewModelScope.launch {
            delay(800)
            while (isActive && currentObservedConversationId() == id) {
                val session = sessions[id]
                val fast = session?.inFlightTurnId != null ||
                    (session?.optimisticThinkingUntilMs ?: 0L) > System.currentTimeMillis() ||
                    System.currentTimeMillis() < boostPollingUntil
                runCatching { syncConversationTimeline(id, forceRows = fast) }
                if (fast) {
                    delay(900)
                } else {
                    for (step in 0 until 8) {
                        if (!isActive || currentObservedConversationId() != id) break
                        if (sessions[id]?.inFlightTurnId != null || System.currentTimeMillis() < boostPollingUntil) break
                        delay(450)
                    }
                }
            }
        }
    }

    fun refreshConversations() {
        viewModelScope.launch {
            runCatching { loadConversations() }.onFailure { fail(it) }
        }
    }

    fun createConversation(
        workspaceId: String,
        agentId: String,
        title: String,
        prompt: String = "",
        modeId: String? = null,
        config: Map<String, String> = emptyMap(),
    ) {
        if (!_state.value.connection.allowsWrites) return
        viewModelScope.launch {
            runCatching {
                val resolvedWorkspaceId = workspaceId.ifBlank { currentCollaborationWorkspaceId() }
                if (resolvedWorkspaceId.isBlank()) error("当前没有可用项目工作区，请先在桌面端导入项目")
                val resolvedAgentId = agentId.ifBlank {
                    _state.value.catalog?.agents?.firstOrNull { it.usable }?.id
                        ?: _state.value.catalog?.agents?.firstOrNull()?.id
                        ?: "claude_code"
                }
                val (origin, token) = live()
                val created = withContext(Dispatchers.IO) {
                    api.createConversation(
                        origin,
                        token,
                        resolvedWorkspaceId,
                        resolvedAgentId,
                        title.ifBlank { null },
                        null,
                    )
                }
                locallyCreatedConversationIds.add(created.id)
                knownConversationIds.add(created.id)
                unmarkManuallyCompleted(created.id)
                val agent = _state.value.catalog?.agents?.find { it.id == resolvedAgentId }
                val boundAgent = created.agentId.ifBlank { resolvedAgentId }
                val boundWorkspace = created.workspaceId.ifBlank { resolvedWorkspaceId }
                val session = sessions.getOrPut(created.id) {
                    TimelineSession().also { createdSession ->
                        createdSession.conversationId = created.id
                        createdSession.title = title.ifBlank { created.title }
                        createdSession.agentId = boundAgent
                        createdSession.workspaceId = boundWorkspace
                    }
                }.apply {
                    this.agentId = boundAgent
                    this.workspaceId = boundWorkspace
                    if (title.isNotBlank()) this.title = title
                }
                val bound = _state.value.catalog?.agents?.find { it.id == boundAgent } ?: agent
                applyCreateTimeSessionConfig(
                    session,
                    modes = bound?.sessionModes.orEmpty(),
                    currentModeId = modeId.orEmpty().ifBlank { bound?.currentModeId.orEmpty() },
                    options = bound?.sessionConfig.orEmpty(),
                    selected = config,
                )
                if (prompt.isNotBlank()) {
                    boostPollingUntil = System.currentTimeMillis() + 30_000L
                    synchronized(session) {
                        session.beginOptimisticSend(prompt)
                    }
                }
                val summary = created.copy(
                    workspaceId = boundWorkspace,
                    title = title.ifBlank { created.title },
                    agentId = boundAgent,
                    status = if (prompt.isNotBlank()) "inprogress" else created.status,
                )
                _state.update { state ->
                    state.copy(
                        conversations = listOf(summary) + state.conversations.filterNot { it.id == summary.id },
                    )
                }
                openConversation(created.id)

                // Apply mode/config & initial prompt in background without blocking navigation
                viewModelScope.launch {
                    runCatching {
                        withContext(Dispatchers.IO) {
                            if (!modeId.isNullOrBlank()) {
                                runCatching { api.setSessionMode(origin, token, created.id, modeId) }
                            }
                            config.forEach { (key, value) ->
                                if (key.isNotBlank() && value.isNotBlank()) {
                                    runCatching { api.setSessionConfigOption(origin, token, created.id, key, value) }
                                }
                            }
                            if (prompt.isNotBlank()) {
                                api.submitInput(origin, token, created.id, boundAgent, boundWorkspace, prompt)
                            }
                        }
                        if (prompt.isNotBlank()) {
                            syncConversationTimeline(created.id, forceRows = true)
                        }
                        runCatching { loadConversations(silent = true) }
                    }.onFailure { err ->
                        synchronized(session) { session.clearOptimisticSend() }
                        publishTimeline(session)
                        fail(err)
                    }
                }
            }.onFailure { fail(it) }
        }
    }

    fun pinConversation(conversationId: String, pinned: Boolean) {
        if (!_state.value.connection.allowsWrites) return
        viewModelScope.launch {
            runCatching {
                val (origin, token) = live()
                withContext(Dispatchers.IO) { api.setConversationPinned(origin, token, conversationId, pinned) }
                loadConversations()
            }.onFailure { fail(it) }
        }
    }

    fun archiveConversation(conversationId: String) {
        if (!_state.value.connection.allowsWrites) return
        viewModelScope.launch {
            runCatching {
                val (origin, token) = live()
                withContext(Dispatchers.IO) { api.archiveConversation(origin, token, conversationId) }
                loadConversations()
                if ((_state.value.route as? Route.Timeline)?.conversationId == conversationId) {
                    _state.update { it.copy(route = Route.Conversations, timeline = null) }
                }
            }.onFailure { fail(it) }
        }
    }

    fun deleteConversation(conversationId: String) {
        if (!_state.value.connection.allowsWrites) return
        viewModelScope.launch {
            runCatching {
                val (origin, token) = live()
                withContext(Dispatchers.IO) { api.deleteConversation(origin, token, conversationId) }
                loadConversations()
                if ((_state.value.route as? Route.Timeline)?.conversationId == conversationId) {
                    _state.update { it.copy(route = Route.Conversations, timeline = null) }
                }
            }.onFailure { fail(it) }
        }
    }

    fun setSessionMode(conversationId: String, modeId: String) {
        if (!_state.value.connection.allowsWrites || modeId.isBlank()) return
        sessions[conversationId]?.let { session ->
            session.currentModeId = modeId
            publishTimeline(session)
        }
        viewModelScope.launch {
            runCatching {
                val (origin, token) = live()
                withContext(Dispatchers.IO) { api.setSessionMode(origin, token, conversationId, modeId) }
            }.onFailure { fail(it) }
        }
    }

    fun setSessionConfig(conversationId: String, key: String, value: String) {
        if (!_state.value.connection.allowsWrites || key.isBlank()) return
        sessions[conversationId]?.let { session ->
            synchronized(session) {
                val index = session.sessionConfig.indexOfFirst { it.key == key }
                if (index >= 0) {
                    val existing = session.sessionConfig[index]
                    val nextChoices = if (existing.choices.any { it.value == value }) {
                        existing.choices
                    } else {
                        existing.choices + CatalogAgent.makeCustomChoice(value)
                    }
                    session.sessionConfig[index] = existing.copy(value = value, choices = nextChoices)
                } else {
                    session.sessionConfig += CatalogAgent.makeCustomModelOption(key = key, modelId = value)
                }
            }
            publishTimeline(session)
        }
        viewModelScope.launch {
            runCatching {
                val (origin, token) = live()
                withContext(Dispatchers.IO) { api.setSessionConfigOption(origin, token, conversationId, key, value) }
            }.onFailure { fail(it) }
        }
    }

    fun compact(conversationId: String) {
        send(conversationId, "/compact")
    }

    fun renameConversation(conversationId: String, title: String) {
        if (!_state.value.connection.allowsWrites || title.isBlank()) return
        viewModelScope.launch {
            runCatching {
                val (origin, token) = live()
                withContext(Dispatchers.IO) { api.renameConversation(origin, token, conversationId, title) }
                loadConversations()
                sessions[conversationId]?.title = title
                sessions[conversationId]?.let(::publishTimeline)
            }.onFailure { fail(it) }
        }
    }

    fun setConversationStatus(conversationId: String, status: String) {
        if (!_state.value.connection.allowsWrites) return
        viewModelScope.launch {
            runCatching {
                val (origin, token) = live()
                withContext(Dispatchers.IO) { api.setConversationStatus(origin, token, conversationId, status) }
                loadConversations()
            }.onFailure { fail(it) }
        }
    }

    fun dismissSessionNotice(conversationId: String, noticeId: String) {
        sessions[conversationId]?.notices?.removeAll { it.id == noticeId }
        sessions[conversationId]?.let(::publishTimeline)
    }

    fun createWorkspace(projectId: String, name: String, branch: String?, onCreated: (String) -> Unit) {
        if (!_state.value.connection.allowsWrites) return
        viewModelScope.launch {
            runCatching {
                val (origin, token) = live()
                val created = withContext(Dispatchers.IO) {
                    api.createWorkspace(origin, token, projectId, name, branch)
                }
                fetchCatalog()
                onCreated(created.id)
            }.onFailure { fail(it) }
        }
    }

    fun send(conversationId: String, text: String) {
        if (!_state.value.connection.allowsWrites || text.isBlank()) return
        unmarkManuallyCompleted(conversationId)
        val summary = selectedConversation(conversationId)
        val session = sessions.getOrPut(conversationId) {
            TimelineSession().also {
                it.conversationId = conversationId
                it.title = summary?.title.orEmpty()
                it.agentId = summary?.agentId.orEmpty()
                it.workspaceId = summary?.workspaceId.orEmpty()
            }
        }
        val agentId = synchronized(session) {
            if (session.agentId.isBlank()) session.agentId = summary?.agentId.orEmpty()
            if (session.workspaceId.isBlank()) session.workspaceId = summary?.workspaceId.orEmpty()
            val resolvedAg = session.agentId.ifBlank { summary?.agentId.orEmpty() }
                .ifBlank {
                    _state.value.catalog?.agents?.firstOrNull { it.usable }?.id
                        ?: _state.value.catalog?.agents?.firstOrNull()?.id
                        ?: "claude_code"
                }
            session.agentId = resolvedAg
            session.beginOptimisticSend(text)
            resolvedAg
        }
        boostPollingUntil = System.currentTimeMillis() + 30_000L
        publishTimeline(session)

        viewModelScope.launch {
            runCatching {
                val workspaceId = synchronized(session) { session.workspaceId }
                    .ifBlank { summary?.workspaceId.orEmpty() }
                    .ifBlank { currentCollaborationWorkspaceId() }
                if (workspaceId.isBlank()) error("会话还没有工作区")
                synchronized(session) { session.workspaceId = workspaceId }
                val (origin, token) = live()
                withContext(Dispatchers.IO) {
                    api.submitInput(origin, token, conversationId, agentId, workspaceId, text)
                }
                syncConversationTimeline(conversationId, forceRows = true)
            }.onFailure { err ->
                synchronized(session) { session.clearOptimisticSend() }
                publishTimeline(session)
                fail(err)
            }
        }
    }

    fun markSessionViewed(conversationId: String) {
        if (!_state.value.connection.allowsWrites || conversationId.isBlank()) return
        viewModelScope.launch {
            runCatching {
                mutateKanbanSessionViewed(conversationId)
                loadConversations(silent = true)
            }
        }
    }

    fun setManualSessionStatus(sessionId: String, status: KanbanSessionStatus) {
        if (!_state.value.connection.allowsWrites) return
        val nextSet = _state.value.manuallyCompletedSessionIds.toMutableSet().apply {
            if (status == KanbanSessionStatus.Done) add(sessionId) else remove(sessionId)
        }
        prefs.edit().putStringSet(PREF_MANUALLY_COMPLETED_SESSIONS, nextSet).apply()
        _state.update { it.copy(manuallyCompletedSessionIds = nextSet) }
        viewModelScope.launch {
            runCatching { mutateKanbanSessionStatus(sessionId, status) }.onFailure { fail(it) }
        }
    }

    private fun unmarkManuallyCompleted(sessionId: String) {
        if (sessionId !in _state.value.manuallyCompletedSessionIds) return
        val nextSet = _state.value.manuallyCompletedSessionIds - sessionId
        prefs.edit().putStringSet(PREF_MANUALLY_COMPLETED_SESSIONS, nextSet).apply()
        _state.update { it.copy(manuallyCompletedSessionIds = nextSet) }
    }

    fun updateCollabUnreadCount(count: Int) {
        val safe = count.coerceAtLeast(0)
        if (_state.value.collabUnreadCount != safe) {
            _state.update { it.copy(collabUnreadCount = safe) }
        }
    }

    fun cancelQueuedInput(conversationId: String, inputId: String, revision: Long) {
        if (!_state.value.connection.allowsWrites) return
        viewModelScope.launch {
            runCatching {
                val (origin, token) = live()
                withContext(Dispatchers.IO) { api.cancelConversationInput(origin, token, conversationId, inputId, revision) }
                sessions[conversationId]?.queued?.removeAll { it.id == inputId }
                sessions[conversationId]?.let(::publishTimeline)
            }.onFailure { fail(it) }
        }
    }

    fun preferWorkspace(conversationId: String, workspaceId: String) {
        if (workspaceId.isBlank()) return
        sessions[conversationId]?.workspaceId = workspaceId
        sessions[conversationId]?.let(::publishTimeline)
    }

    fun cancel(conversationId: String) {
        if (!_state.value.connection.allowsWrites) return
        viewModelScope.launch {
            runCatching {
                val (origin, token) = live()
                withContext(Dispatchers.IO) { api.cancelTurn(origin, token, conversationId) }
            }.onFailure { fail(it) }
        }
    }

    fun retryInterrupted(conversationId: String) {
        val session = sessions[conversationId] ?: return
        send(conversationId, "继续")
        session.agentId
    }

    fun approve(item: PendingItem, optionId: String) {
        if (!_state.value.connection.allowsWrites) return
        viewModelScope.launch {
            runCatching {
                boostPollingUntil = System.currentTimeMillis() + 30_000L
                val (origin, token) = live()
                withContext(Dispatchers.IO) {
                    when (item.kind) {
                        dev.vibex.companion.PendingKind.Permission ->
                            api.respondPermission(origin, token, item.conversationId, item.id, optionId)
                        else -> api.respondQuestion(origin, token, item.conversationId, item.id, optionId)
                    }
                }
                syncConversationTimeline(item.conversationId)
            }.onFailure { fail(it) }
        }
    }

    fun respondPermission(
        conversationId: String,
        permissionId: String,
        optionId: String?,
        persist: Boolean = false,
        onDone: () -> Unit = {},
    ) {
        if (!_state.value.connection.allowsWrites) {
            onDone()
            return
        }
        viewModelScope.launch {
            runCatching {
                boostPollingUntil = System.currentTimeMillis() + 30_000L
                val (origin, token) = live()
                withContext(Dispatchers.IO) {
                    api.respondPermission(origin, token, conversationId, permissionId, optionId, persist)
                }
                sessions[conversationId]?.let { session ->
                    if (session.permissionPrompt?.id == permissionId) {
                        session.permissionPrompt = null
                    }
                    session.rows.replaceAll { row ->
                        if (row.pendingKind == dev.vibex.companion.PendingKind.Permission && row.pendingId == permissionId) {
                            row.copy(pendingKind = null, tone = dev.vibex.companion.TimelineTone.Quiet)
                        } else {
                            row
                        }
                    }
                    publishTimeline(session)
                }
                syncConversationTimeline(conversationId)
            }.onFailure { fail(it) }
            onDone()
        }
    }

    fun respondQuestionContent(
        conversationId: String,
        questionId: String,
        content: dev.vibex.remote.v1.JsonValue?,
        onDone: () -> Unit = {},
    ) {
        if (!_state.value.connection.allowsWrites) {
            onDone()
            return
        }
        viewModelScope.launch {
            runCatching {
                boostPollingUntil = System.currentTimeMillis() + 30_000L
                val (origin, token) = live()
                withContext(Dispatchers.IO) {
                    api.respondQuestion(origin, token, conversationId, questionId, content)
                }
                sessions[conversationId]?.let { session ->
                    if (session.pendingQuestion?.id == questionId) {
                        session.pendingQuestion = null
                    }
                    session.rows.replaceAll { row ->
                        if (row.pendingKind == dev.vibex.companion.PendingKind.Question && row.pendingId == questionId) {
                            row.copy(pendingKind = null, tone = dev.vibex.companion.TimelineTone.Quiet)
                        } else {
                            row
                        }
                    }
                    publishTimeline(session)
                }
                syncConversationTimeline(conversationId)
            }.onFailure { fail(it) }
            onDone()
        }
    }

    fun fetchWorkspaceTree(
        workspaceId: String,
        path: String = "",
        onResult: (Result<dev.vibex.companion.WorkspaceTree>) -> Unit,
    ) {
        viewModelScope.launch {
            val result = runCatching {
                val (origin, token) = live()
                withContext(Dispatchers.IO) { api.workspaceTree(origin, token, workspaceId, path) }
            }
            onResult(result)
        }
    }

    fun fetchWorkspaceFile(
        workspaceId: String,
        path: String,
        onResult: (Result<dev.vibex.companion.WorkspaceFile>) -> Unit,
    ) {
        viewModelScope.launch {
            val result = runCatching {
                val (origin, token) = live()
                withContext(Dispatchers.IO) { api.workspaceFile(origin, token, workspaceId, path) }
            }
            onResult(result)
        }
    }

    fun fetchWorkspaceDiff(
        workspaceId: String,
        conversationId: String = "",
        onResult: (Result<List<dev.vibex.companion.FileDiff>>) -> Unit,
    ) {
        viewModelScope.launch {
            val result = runCatching {
                val (origin, token) = live()
                withContext(Dispatchers.IO) { api.workspaceDiff(origin, token, workspaceId, conversationId) }
            }
            onResult(result)
        }
    }

    fun loadCatalog() {
        viewModelScope.launch {
            runCatching { fetchCatalog() }.onFailure { fail(it) }
        }
    }

    fun loadSlashCommands(conversationId: String, agentId: String, workspaceId: String) {
        if (agentId.isBlank()) return
        viewModelScope.launch {
            val commands = runCatching {
                val (origin, token) = live()
                withContext(Dispatchers.IO) { api.listSlashCommands(origin, token, agentId, workspaceId) }
            }.getOrDefault(emptyList())
            sessions[conversationId]?.let { session ->
                session.skillCommands.clear()
                session.skillCommands += commands
                publishTimeline(session)
            }
        }
    }

    fun loadSlashCommandsForComposer(
        agentId: String,
        workspaceId: String?,
        onLoaded: (List<dev.vibex.companion.ComposerToken>) -> Unit,
    ) {
        if (agentId.isBlank()) {
            onLoaded(emptyList())
            return
        }
        viewModelScope.launch {
            val commands = runCatching {
                val (origin, token) = live()
                withContext(Dispatchers.IO) { api.listSlashCommands(origin, token, agentId, workspaceId) }
            }.getOrDefault(emptyList())
            onLoaded(commands)
        }
    }

    fun remoteScreenSessionTarget(): Triple<HostOrigin, String, HostApi>? {
        val originStr = _state.value.activeOrigin ?: return null
        val hostId = _state.value.selectedHostId ?: return null
        val token = credentials.get(hostId) ?: return null
        val origin = runCatching { HostOrigin.parse(originStr) }.getOrNull() ?: return null
        return Triple(origin, token, api)
    }

    fun loadWorkspaceEntries(workspaceId: String, onLoaded: (List<dev.vibex.companion.WorkspaceEntry>) -> Unit) {
        if (workspaceId.isBlank()) {
            onLoaded(emptyList())
            return
        }
        viewModelScope.launch {
            val entries = runCatching {
                val (origin, token) = live()
                withContext(Dispatchers.IO) { api.listWorkspaceEntries(origin, token, workspaceId) }
            }.getOrDefault(emptyList())
            onLoaded(entries)
        }
    }

    fun loadArtifactPaths(conversationId: String, onLoaded: (List<String>) -> Unit) {
        viewModelScope.launch {
            val paths = runCatching {
                val (origin, token) = live()
                withContext(Dispatchers.IO) { api.listArtifacts(origin, token, conversationId) }
            }.getOrDefault(emptyList())
            onLoaded(paths)
        }
    }

    fun loadProjectSessionCount(projectId: String, onLoaded: (Int?) -> Unit) {
        viewModelScope.launch {
            val count = runCatching {
                val (origin, token) = live()
                withContext(Dispatchers.IO) { api.listRecent(origin, token, _state.value.sinceDays, projectId).size }
            }.getOrNull()
            onLoaded(count)
        }
    }

    fun loadWorkspaceDiffs(workspaceId: String, conversationId: String) {
        viewModelScope.launch {
            _state.update { it.copy(diffsLoading = true) }
            val diffs = runCatching {
                val (origin, token) = live()
                withContext(Dispatchers.IO) { api.listWorkspaceDiffs(origin, token, workspaceId, conversationId) }
            }.getOrDefault(emptyList())
            _state.update { it.copy(workspaceDiffs = diffs, diffsLoading = false) }
        }
    }

    private fun currentCollaborationWorkspaceId(): String {
        val state = _state.value
        val projectId = state.selectedProjectId ?: state.catalog?.projects?.firstOrNull()?.id
        return state.catalog?.workspaces.orEmpty()
            .firstOrNull { projectId == null || it.projectId == projectId }?.id
            ?: state.conversations.firstOrNull()?.workspaceId.orEmpty()
    }

    fun loadCollaboration() {
        viewModelScope.launch {
            _state.update { it.copy(collaborationLoading = true) }
            runCatching {
                val (origin, token) = live()
                val wsId = currentCollaborationWorkspaceId()
                val threads = withContext(Dispatchers.IO) { api.listCollaborationThreads(origin, token, wsId) }
                _state.update { it.copy(collaborationThreads = threads, collaborationLoading = false) }
                val activeThread = _state.value.selectedThread
                if (activeThread != null) {
                    val messages = withContext(Dispatchers.IO) { api.listCollaborationMessages(origin, token, activeThread.id) }
                    _state.update { it.copy(collaborationMessages = messages) }
                }
            }.onFailure {
                _state.update { s -> s.copy(collaborationLoading = false) }
            }
        }
    }

    fun openCollaborationThread(thread: CollaborationThreadSummary) {
        _state.update { it.copy(selectedThread = thread, collaborationMessages = emptyList()) }
        viewModelScope.launch {
            runCatching {
                val (origin, token) = live()
                val messages = withContext(Dispatchers.IO) { api.listCollaborationMessages(origin, token, thread.id) }
                _state.update { it.copy(collaborationMessages = messages) }
            }
        }
    }

    fun closeCollaborationThread() {
        _state.update { it.copy(selectedThread = null, collaborationMessages = emptyList()) }
    }

    fun sendCollaborationMessage(content: String) {
        val thread = _state.value.selectedThread ?: return
        if (content.isBlank() || !_state.value.connection.allowsWrites) return
        viewModelScope.launch {
            runCatching {
                val (origin, token) = live()
                withContext(Dispatchers.IO) { api.submitCollaborationMessage(origin, token, thread.id, content) }
                val messages = withContext(Dispatchers.IO) { api.listCollaborationMessages(origin, token, thread.id) }
                _state.update { it.copy(collaborationMessages = messages) }
            }.onFailure { fail(it) }
        }
    }

    fun createCollaborationGroup(name: String) {
        if (name.isBlank() || !_state.value.connection.allowsWrites) return
        viewModelScope.launch {
            runCatching {
                val (origin, token) = live()
                val wsId = currentCollaborationWorkspaceId()
                withContext(Dispatchers.IO) { api.createCollaborationGroup(origin, token, wsId, name) }
                loadCollaboration()
            }.onFailure { fail(it) }
        }
    }

    fun createCollaborationBot(name: String, agentId: String, description: String) {
        if (name.isBlank() || !_state.value.connection.allowsWrites) return
        viewModelScope.launch {
            runCatching {
                val (origin, token) = live()
                val wsId = currentCollaborationWorkspaceId()
                withContext(Dispatchers.IO) {
                    api.createCollaborationBot(origin, token, wsId, name, agentId.ifBlank { "claude_code" }, description)
                }
                loadCollaboration()
            }.onFailure { fail(it) }
        }
    }

    fun loadExtensionsCatalog() {
        viewModelScope.launch {
            _state.update { it.copy(extensionsLoading = true) }
            runCatching {
                val (origin, token) = live()
                val wsId = currentCollaborationWorkspaceId()
                val skills = withContext(Dispatchers.IO) { api.listSkillsCatalog(origin, token) }
                val mcps = withContext(Dispatchers.IO) { api.listMcpCatalog(origin, token) }
                val plugins = withContext(Dispatchers.IO) { api.listPluginCatalog(origin, token) }
                val roles = withContext(Dispatchers.IO) { api.listSubagentRoles(origin, token, wsId) }
                _state.update {
                    it.copy(
                        skillsCatalog = skills,
                        mcpCatalog = mcps,
                        pluginsCatalog = plugins,
                        subagentRoles = roles,
                        extensionsLoading = false,
                    )
                }
            }.onFailure {
                _state.update { s -> s.copy(extensionsLoading = false) }
            }
        }
    }

    private suspend fun fetchCatalog() {
        _state.update { it.copy(catalogLoading = true) }
        try {
            val (origin, token) = live()
            val catalog = withContext(Dispatchers.IO) { api.catalog(origin, token) }
            val selected = _state.value.selectedProjectId
            val resolvedProject = if (selected == null || catalog.projects.any { it.id == selected }) {
                selected
            } else {
                null
            }
            _state.update {
                it.copy(
                    catalog = catalog,
                    catalogLoading = false,
                    selectedProjectId = resolvedProject,
                    error = null,
                )
            }
            loadConversations()
        } catch (error: Throwable) {
            _state.update { it.copy(catalogLoading = false) }
            throw error
        }
    }

    /**
     * The account relay URL of a desktop signed in to the same account. It lets the phone reach
     * that desktop off-LAN even when the profile never learned a published origin.
     */
    private fun accountTenantOriginFor(hostId: String): String? {
        val current = _state.value
        if (!current.accountSignedIn || current.accountOverview?.canUseCloudRelay == false) return null
        val rawHostId = AccountDesktops.rawHostId(hostId)
        if (current.accountDesktops.none { it.hostId == rawHostId }) return null
        val relayBase = AccountDesktops.relayBase(
            current.accountOverview?.assignedRelayServer,
            PairingClient.DEFAULT_OFFICIAL_RELAY_BASE,
        )
        return AccountDesktops.tenantOrigin(relayBase, rawHostId)
    }

    private fun handleForcedOfflineByRevocation(hostId: String? = _state.value.selectedHostId) {
        val targetId = hostId ?: selectedProfile()?.hostId
        if (!targetId.isNullOrBlank()) {
            credentials.remove(targetId)
        }
        val remaining = if (targetId.isNullOrBlank()) emptyList() else _state.value.profiles.filterNot { it.hostId == targetId }
        persist { it.copy(selectedHostId = remaining.firstOrNull()?.hostId, profiles = remaining) }
        socket.close()
        pingJob?.cancel()
        _state.update {
            it.copy(
                profiles = remaining,
                selectedHostId = remaining.firstOrNull()?.hostId,
                activeOrigin = null,
                connection = ConnectionState.Offline,
                realtimeRttMs = null,
                connectionFailureReason = REVOKED_FAILURE_REASON,
                conversations = emptyList(),
                timeline = null,
                inbox = emptyList(),
                pairing = false,
                error = REVOKED_NOTICE,
            )
        }
    }

    private suspend fun redeemOrMerge(
        invitation: dev.vibex.companion.PairingInvitation,
        replaceExistingMobile: Boolean = false,
    ) {
        val result = withContext(Dispatchers.IO) {
            pairing.redeemInvitation(
                invitation = invitation,
                deviceName = Build.MODEL,
                replaceExistingMobile = replaceExistingMobile,
            )
        }
        val matchedDiscovered = _state.value.discoveredHosts.firstOrNull {
            PairingClient.migrateLegacyRelayOrigin(it.origin) == result.session.origin.value
        }
        val resolvedHostId = invitation.hostId?.takeIf { it.isNotBlank() }
            ?: matchedDiscovered?.hostId?.takeIf { it.isNotBlank() }
            ?: result.hostId
        credentials.put(resolvedHostId, result.session.credential.access_token)
        val displayHost = result.session.origin.value
            .removePrefix("http://")
            .removePrefix("https://")
            .substringBefore(":")
        // Synthetic bare-code invitations bundle candidate origins from multiple hosts;
        // only persist the winning origin so Computer #1's URL never pollutes Computer #2's profile.
        val storedReachability = if (invitation.hostId.isNullOrBlank()) {
            listOf(StoredReachability(result.session.origin.value, "paired"))
        } else {
            invitation.reachability.map { StoredReachability(it.origin.value, it.kind) }
                .ifEmpty { listOf(StoredReachability(result.session.origin.value, "paired")) }
        }
        val profile = HostProfile(
            hostId = resolvedHostId,
            name = matchedDiscovered?.displayName ?: "Dimo ($displayHost)",
            deviceId = result.session.credential.device_id,
            reachability = storedReachability,
            lastSuccessOrigin = result.session.origin.value,
            lastSyncAt = System.currentTimeMillis(),
            selectedProjectId = null,
        )
        upsertProfile(profile, selected = true)
        setAccountLoginRequested(false)
        _state.update { it.copy(notice = null, route = Route.Conversations, triedOrigins = result.tried) }
        connect(profile)
    }

    private fun inferTransportPath(originUrl: String, profile: HostProfile): String {
        val lower = originUrl.lowercase()
        if (lower.contains("://127.0.0.1") || lower.contains("://localhost")) return "USB / 本机直连"
        if (Regex("""^https?://100\.(6[4-9]|[7-9]\d|1[01]\d|12[0-7])\.""").containsMatchIn(lower)) {
            return "Tailscale P2P"
        }
        val kind = profile.reachability.find { it.origin == originUrl }?.kind?.lowercase()
        if (kind == "webrtc") return "WebRTC P2P"
        if (lower.contains("/t/") || lower.contains("dimo-ai.com") || lower.contains("vibex.xforever.xin")) return "Dimo 云中继"
        if (kind == "published" || kind == "tunnel" || lower.startsWith("https://")) return "Dimo 云中继"
        val isPrivateLan = Regex("""^http://(192\.168\.|10\.|172\.(1[6-9]|2\d|3[0-1])\.)""").containsMatchIn(lower)
        if (!isPrivateLan) return "Dimo 云中继"
        return "LAN 局域网直连"
    }

    private suspend fun connect(profile: HostProfile, allowCloudSwitch: Boolean = false, force: Boolean = false) {
        val requestedAtMs = System.currentTimeMillis()
        connectMutex.withLock {
            val currentProfile = migrateProfileOrigins(
                _state.value.profiles.find { it.hostId == profile.hostId } ?: profile,
            )
            val alreadyConnected = _state.value.connection == ConnectionState.Online &&
                _state.value.selectedHostId == currentProfile.hostId &&
                !_state.value.activeOrigin.isNullOrBlank() &&
                socketDownSinceMs == null
            if (alreadyConnected && (!force || lastConnectSuccessMs >= requestedAtMs)) {
                loadCatalogSilent()
                return@withLock
            }
            _state.update {
                it.copy(
                    connection = if (it.connection == ConnectionState.Recovering || (force && it.connection == ConnectionState.Online)) it.connection else ConnectionState.Connecting,
                    error = null,
                    triedOrigins = emptyList(),
                )
            }
            val token = credentials.get(currentProfile.hostId)
            if (token.isNullOrBlank()) {
                handleForcedOfflineByRevocation(currentProfile.hostId)
                return@withLock
            }
            val targets = currentProfile.reachability.mapNotNull {
                val migratedOrigin = PairingClient.migrateLegacyRelayOrigin(it.origin)
                if (migratedOrigin.contains("/t/")) {
                    PairingClient.rememberRelayBase(migratedOrigin)
                }
                runCatching { ReachabilityTarget(HostOrigin.parse(migratedOrigin), it.kind) }.getOrNull()
            }.toMutableList()
            val migratedLastSuccess = currentProfile.lastSuccessOrigin?.let(PairingClient::migrateLegacyRelayOrigin)
            val order = OriginOrder.probeOrder(targets, migratedLastSuccess).toMutableList()
            val tried = mutableListOf<String>()
            var lastError: Exception? = null
            val connectStartMs = System.currentTimeMillis()

            fun isLanOriginUrl(url: String): Boolean {
                val lower = url.lowercase()
                if (lower.contains("/t/")) return false
                return lower.contains("://127.0.0.1") ||
                    lower.contains("://10.0.2.2") ||
                    lower.contains("://localhost") ||
                    lower.contains("://[fd") ||
                    lower.contains("://[fe80") ||
                    Regex("""^http://(192\.168\.|10\.|172\.(1[6-9]|2\d|3[0-1])\.)""").containsMatchIn(lower)
            }

            val customBase = normalizeCustomRelayOrigin(_state.value.customRelayOrigin)
            if (customBase.isNotEmpty() && !currentProfile.hostId.startsWith("host:")) {
                val customUrl = if (customBase.contains("/t/")) customBase else "$customBase/t/${currentProfile.hostId}"
                val customOrigin = runCatching { HostOrigin.parse(customUrl) }.getOrNull()
                if (customOrigin != null && order.none { it.value == customOrigin.value }) {
                    order.add(customOrigin)
                }
            }
            val canUseCloudRelay = (_state.value.accountSignedIn && (_state.value.accountOverview?.canUseCloudRelay == true)) || customBase.isNotEmpty()
            val wasLanMode = !allowCloudSwitch &&
                !canUseCloudRelay &&
                migratedLastSuccess != null &&
                isLanOriginUrl(migratedLastSuccess)

            suspend fun tryConnectOrigin(origin: HostOrigin): Boolean {
                tried += origin.value
                val verifyHost = withContext(Dispatchers.IO) {
                    PairingClient.probeHostHealth(
                        originUrl = origin.value,
                        timeoutMs = if (isLanOriginUrl(origin.value)) 800 else 5_000,
                        expectedHostId = currentProfile.hostId.takeUnless { it.startsWith("host:") },
                    )
                }
                if (verifyHost == null) {
                    throw IllegalStateException("电脑端暂未响应")
                }
                val (caps, serverReachability) = withContext(Dispatchers.IO) {
                    api.capabilitiesWithReachability(origin, token)
                }
                val totalDuration = (System.currentTimeMillis() - connectStartMs).coerceAtLeast(1L)
                if (caps.protocol_version.substringBefore('.') != "1") {
                    _state.update {
                        it.copy(
                            connection = ConnectionState.Incompatible,
                            triedOrigins = tried,
                            realtimeRttMs = null,
                            connectionFailureReason = "协议版本不兼容 (${caps.protocol_version})",
                        )
                    }
                    return true
                }
                val warmRttMs = withContext(Dispatchers.IO) {
                    val t0 = System.nanoTime()
                    val ok = runCatching { api.health(origin) }.isSuccess
                    if (ok) ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L) else null
                }
                val syncedTargets = serverReachability.map {
                    val migrated = PairingClient.migrateLegacyRelayOrigin(it.origin.value)
                    if (migrated.contains("/t/")) {
                        PairingClient.rememberRelayBase(migrated)
                    }
                    StoredReachability(migrated, it.kind)
                }
                val selfOrigin = PairingClient.migrateLegacyRelayOrigin(origin.value)
                val selfKind = if (selfOrigin.startsWith("https://") || selfOrigin.contains("/t/")) "published" else "lan"
                if (selfKind == "lan") {
                    declinedCloudFallbackHostIds.remove(currentProfile.hostId)
                }
                val mergedReachability = (syncedTargets + currentProfile.reachability + StoredReachability(selfOrigin, selfKind))
                    .map { it.copy(origin = PairingClient.migrateLegacyRelayOrigin(it.origin)) }
                    .filterNot { it.origin.contains(":17890") }
                    .distinctBy { it.origin }
                val updatedProfile = currentProfile.copy(
                    reachability = mergedReachability,
                    lastSuccessOrigin = selfOrigin,
                    lastSyncAt = System.currentTimeMillis(),
                )
                upsertProfile(updatedProfile, true)
                lastConnectSuccessMs = System.currentTimeMillis()
                _state.update {
                    it.copy(
                        connection = ConnectionState.Online,
                        activeOrigin = selfOrigin,
                        triedOrigins = tried,
                        hostVersion = caps.server_version,
                        hostProtocol = caps.protocol_version,
                        hostCapabilities = caps.capabilities,
                        lastConnectDurationMs = totalDuration,
                        realtimeRttMs = warmRttMs,
                        transportPath = inferTransportPath(selfOrigin, updatedProfile),
                        connectionFailureReason = null,
                        pendingCloudFallbackOrigin = null,
                        pendingCloudFallbackHostName = null,
                        desktopConnect = null,
                        error = null,
                    )
                }
                bindSocket(selfOrigin, token)
                loadCatalogSilent()
                return true
            }

            suspend fun tryDiscoverOnLan(): Boolean {
                val emulator = isEmulator()
                val discovered = withContext(Dispatchers.IO) {
                    runCatching { PairingClient.discoverLanHosts(includeEmulatorLoopback = emulator) }
                        .getOrDefault(emptyList())
                }
                val matchedHost = discovered.find { it.hostId == currentProfile.hostId } ?: discovered.firstOrNull {
                    currentProfile.hostId.startsWith("host:")
                }
                if (matchedHost != null && !tried.contains(matchedHost.origin) && isLanOriginUrl(matchedHost.origin)) {
                    val discoveredOrigin = runCatching { HostOrigin.parse(matchedHost.origin) }.getOrNull()
                    if (discoveredOrigin != null) {
                        if (tryConnectOrigin(discoveredOrigin)) return true
                    }
                }
                return false
            }

            val lanAvailable = isLanTransportAvailable()
            val (lanCandidates, remoteCandidates) = order.partition { isLanOriginUrl(it.value) }
            val lastSuccessIsCloud = migratedLastSuccess?.contains("/t/") == true
            var didRunLanScan = false

            if (lanAvailable) {
                for (origin in lanCandidates) {
                    try {
                        if (tryConnectOrigin(origin)) return@withLock
                    } catch (error: AuthRequiredException) {
                        handleForcedOfflineByRevocation(currentProfile.hostId)
                        return@withLock
                    } catch (error: Exception) {
                        lastError = error
                    }
                }

                // Only run a full 254-IP subnet scan before Cloud Relay when we had LAN candidates
                // that failed and the previous successful connection was not already on Cloud Relay.
                if (lanCandidates.isNotEmpty() && !lastSuccessIsCloud) {
                    didRunLanScan = true
                    try {
                        if (tryDiscoverOnLan()) return@withLock
                    } catch (error: AuthRequiredException) {
                        handleForcedOfflineByRevocation(currentProfile.hostId)
                        return@withLock
                    } catch (error: Exception) {
                        lastError = error
                    }
                }
            }

            // Cloud Relay / Published origins (0ms entry when on cellular or cloud-first)
            val knownOriginStrings = currentProfile.reachability.map { it.origin }
            val rendezvousOrigins = withContext(Dispatchers.IO) {
                runCatching { PairingClient.resolveHostRendezvous(currentProfile.hostId, knownOrigins = knownOriginStrings) }
                    .getOrDefault(emptyList())
            }
            val cleanRemoteCandidates = remoteCandidates.map { it.value }.filterNot { url ->
                val lower = url.lowercase()
                lower.contains("serveousercontent.com") ||
                    lower.contains("serveo.net") ||
                    lower.contains("lhr.life") ||
                    lower.contains(":17890") ||
                    lower.contains(":17891")
            }
            val combinedRemote = (
                listOfNotNull(migratedLastSuccess?.takeIf { !isLanOriginUrl(it) }) +
                    rendezvousOrigins +
                    cleanRemoteCandidates +
                    listOfNotNull(accountTenantOriginFor(currentProfile.hostId))
                ).map(PairingClient::migrateLegacyRelayOrigin).distinct()

            if (wasLanMode) {
                for (rawOrigin in combinedRemote) {
                    val reachable = withContext(Dispatchers.IO) {
                        PairingClient.probeHostHealth(
                            originUrl = rawOrigin,
                            timeoutMs = 5_000,
                            expectedHostId = currentProfile.hostId.takeUnless { it.startsWith("host:") },
                        )
                    }
                    if (reachable != null) {
                        val shouldPrompt = currentProfile.hostId !in declinedCloudFallbackHostIds
                        _state.update {
                            it.copy(
                                connection = ConnectionState.Offline,
                                triedOrigins = tried,
                                realtimeRttMs = null,
                                connectionFailureReason = "局域网已断开",
                                pendingCloudFallbackOrigin = if (shouldPrompt) reachable.origin else it.pendingCloudFallbackOrigin,
                                pendingCloudFallbackHostName = if (shouldPrompt) currentProfile.name else it.pendingCloudFallbackHostName,
                                error = null,
                            )
                        }
                        return@withLock
                    }
                }
            } else {
                for (rawOrigin in combinedRemote) {
                    if (tried.contains(rawOrigin)) continue
                    val parsedOrigin = runCatching { HostOrigin.parse(rawOrigin) }.getOrNull() ?: continue
                    try {
                        if (tryConnectOrigin(parsedOrigin)) return@withLock
                    } catch (error: AuthRequiredException) {
                        handleForcedOfflineByRevocation(currentProfile.hostId)
                        return@withLock
                    } catch (error: Exception) {
                        lastError = error
                    }
                }
            }

            // Last-chance Wi-Fi LAN scan if we prioritized Cloud Relay first and it failed
            if (lanAvailable && !didRunLanScan) {
                try {
                    if (tryDiscoverOnLan()) return@withLock
                } catch (error: AuthRequiredException) {
                    handleForcedOfflineByRevocation(currentProfile.hostId)
                    return@withLock
                } catch (error: Exception) {
                    lastError = error
                }
            }

            val errMsg = lastError?.message.orEmpty()
            val failureReason = when {
                errMsg.contains("sleep", ignoreCase = true) -> "电脑已休眠"
                errMsg.contains("Network is unreachable", ignoreCase = true) ||
                    errMsg.contains("EHOSTUNREACH", ignoreCase = true) -> "网络受限"
                else -> "电脑离线"
            }
            connLog("connect failed reason=$failureReason err=$errMsg attempt=$reconnectAttempt", warn = true)
            val keepRecovering = force &&
                !dev.vibex.companion.ConnectionPolicy.reconnectGivesOffline(reconnectAttempt) &&
                failureReason != "电脑已休眠"
            scheduleReconnect("connect-failed:$failureReason")
            _state.update {
                it.copy(
                    connection = if (failureReason == "电脑已休眠") ConnectionState.HostSleeping
                    else if (keepRecovering) (if (it.connection == ConnectionState.Online) it.connection else ConnectionState.Recovering)
                    else ConnectionState.Offline,
                    triedOrigins = tried,
                    realtimeRttMs = null,
                    connectionFailureReason = failureReason,
                    error = null,
                )
            }
        }
    }

    private fun bindSocket(origin: String, token: String) {
        socket.connect(
            origin = origin,
            token = token,
            onOpen = {
                viewModelScope.launch {
                    markConnected()
                    val openId = currentObservedConversationId()
                    if (!openId.isNullOrBlank()) {
                        attachConversation(openId)
                    }
                }
            },
            onPongRttMs = { rttMs ->
                val normalizedRtt = if (origin.contains("/t/")) (rttMs / 2L).coerceAtLeast(1L) else rttMs
                _state.update { it.copy(realtimeRttMs = normalizedRtt) }
            },
            onEvent = { subscriptionId, event ->
                val conversationId = subscriptions[subscriptionId] ?: (_state.value.route as? Route.Timeline)?.conversationId ?: return@connect
                val session = sessions[conversationId] ?: return@connect
                synchronized(session) {
                    EventFold.apply(session, event)
                }
                if (event.kind == "turn_completed" || event.kind == "turn_failed") {
                    val key = "terminal:$conversationId:${event.sequence}"
                    if (notifiedEventKeys.add(key)) {
                        val project = resolveProjectName(session.workspaceId)
                        val titleText = session.title.ifBlank { "对话任务" }
                        if (event.kind == "turn_failed") {
                            notifyAlertIfAllowed(
                                key,
                                "$project · 会话执行出错",
                                titleText,
                                conversationId,
                            )
                            presentAttentionToast(
                                CompanionAttentionToast(
                                    id = key,
                                    conversationId = conversationId,
                                    workspaceId = session.workspaceId,
                                    agentId = session.agentId,
                                    projectName = project,
                                    title = "$project：会话执行异常",
                                    subtitle = titleText,
                                    kind = AttentionToastKind.Failed(titleText),
                                ),
                            )
                            finishLiveActivity(conversationId, failedMessage = titleText)
                        } else {
                            notifyAlertIfAllowed(
                                key,
                                "$project · 会话已完成",
                                titleText,
                                conversationId,
                            )
                            presentAttentionToast(
                                CompanionAttentionToast(
                                    id = key,
                                    conversationId = conversationId,
                                    workspaceId = session.workspaceId,
                                    agentId = session.agentId,
                                    projectName = project,
                                    title = "$project：会话已完成",
                                    subtitle = titleText,
                                    kind = AttentionToastKind.Completed,
                                ),
                            )
                            finishLiveActivity(conversationId, failedMessage = null)
                        }
                    }
                }
                publishTimeline(session)
            },
            onSnapshot = { subscriptionId, payload ->
                val conversationId = subscriptions[subscriptionId] ?: (_state.value.route as? Route.Timeline)?.conversationId ?: return@connect
                val session = sessions.getOrPut(conversationId) { TimelineSession().also { it.conversationId = conversationId } }
                synchronized(session) {
                    EventFold.applySnapshot(session, payload)
                }
                publishTimeline(session)
            },
            onClosed = { reason ->
                if (reason == "auth") {
                    viewModelScope.launch {
                        handleForcedOfflineByRevocation()
                    }
                } else if (_state.value.connection == ConnectionState.Online ||
                    _state.value.connection == ConnectionState.Recovering
                ) {
                    connLog("ws closed reason=$reason", warn = true)
                    if (socketDownSinceMs == null) socketDownSinceMs = System.currentTimeMillis()
                    // Debounce: only surface Recovering if the link stays down.
                    recoveringJob?.cancel()
                    recoveringJob = viewModelScope.launch {
                        delay(dev.vibex.companion.ConnectionPolicy.RECOVERING_DEBOUNCE_MS)
                        if (dev.vibex.companion.ConnectionPolicy.shouldShowRecovering(socketDownSinceMs, System.currentTimeMillis()) &&
                            _state.value.connection == ConnectionState.Online
                        ) {
                            connLog("down > debounce -> Recovering")
                            _state.update { it.copy(connection = ConnectionState.Recovering) }
                        }
                    }
                    scheduleReconnect("ws-closed")
                }
            },
        )
        pingJob?.cancel()
        pingJob = viewModelScope.launch {
            var lastHttpMs = System.currentTimeMillis()
            var httpFailures = 0
            while (isActive) {
                delay(dev.vibex.companion.ConnectionPolicy.WS_PING_INTERVAL_MS)
                if (_state.value.connection != ConnectionState.Online) continue
                socket.ping()
                val now = System.currentTimeMillis()
                if (!dev.vibex.companion.ConnectionPolicy.shouldRunHttpRefresh(
                        isAppInForeground, _state.value.connection, now - lastHttpMs,
                    )
                ) continue
                lastHttpMs = now
                runCatching { loadConversations(silent = true) }
                val refreshedResult = withContext(Dispatchers.IO) {
                    runCatching { api.capabilitiesWithReachability(HostOrigin.parse(origin), token) }
                }
                val failure = refreshedResult.exceptionOrNull()
                if (failure is AuthRequiredException) {
                    handleForcedOfflineByRevocation()
                    break
                }
                val refreshed = refreshedResult.getOrNull()
                if (refreshed == null) {
                    httpFailures += 1
                    connLog("http refresh failed x$httpFailures: ${failure?.message}", warn = true)
                    // Only a streak means trouble; the WS close path owns real recovery.
                    if (dev.vibex.companion.ConnectionPolicy.pollDegraded(httpFailures)) {
                        httpFailures = 0
                        socketDownSinceMs = socketDownSinceMs ?: System.currentTimeMillis()
                        scheduleReconnect("http-poll-streak", immediate = true)
                    }
                    continue
                }
                httpFailures = 0
                val synced = refreshed.second.map {
                    StoredReachability(PairingClient.migrateLegacyRelayOrigin(it.origin.value), it.kind)
                }
                selectedProfile()?.let { currentProfile ->
                    val merged = (synced + currentProfile.reachability)
                        .map { it.copy(origin = PairingClient.migrateLegacyRelayOrigin(it.origin)) }
                        .distinctBy { it.origin }
                    if (merged != currentProfile.reachability) {
                        upsertProfile(currentProfile.copy(reachability = merged), true)
                    }
                }
            }
        }
    }

    private suspend fun attachConversation(id: String) {
        val summary = _state.value.conversations.find { it.id == id }
        val session = sessions.getOrPut(id) {
            TimelineSession().also {
                it.conversationId = id
                it.title = summary?.title.orEmpty()
                it.agentId = summary?.agentId.orEmpty()
                it.workspaceId = summary?.workspaceId.orEmpty()
            }
        }
        synchronized(session) {
            if (session.agentId.isBlank()) session.agentId = summary?.agentId.orEmpty()
            if (session.workspaceId.isBlank()) session.workspaceId = summary?.workspaceId.orEmpty()
        }
        if (synchronized(session) { session.rows.isEmpty() }) {
            val cached = withContext(Dispatchers.IO) { offline.load(id) }
            if (cached.second.isNotEmpty()) {
                synchronized(session) {
                    EventFold.applyAll(session, cached.second)
                }
                publishTimeline(session)
            }
        }
        if (!_state.value.connection.allowsWrites && _state.value.connection != ConnectionState.Online) {
            return
        }
        val after = synchronized(session) { session.lastSequence }
        val subscriptionId = socket.attach(id, after)
        subscriptions[subscriptionId] = id
        runCatching {
            val (origin, token) = live()
            syncConversationTimeline(id, forceRows = true)
            viewModelScope.launch {
                runCatching {
                    val needControls = synchronized(session) {
                        session.sessionModes.isEmpty() && session.sessionConfig.isEmpty()
                    }
                    if (needControls) {
                        val controls = withContext(Dispatchers.IO) {
                            api.ensureSessionControls(origin, token, id)
                        }
                        synchronized(session) {
                            EventFold.applySessionControls(session, controls)
                        }
                    }
                    val skills = withContext(Dispatchers.IO) {
                        val agId = synchronized(session) { session.agentId }.ifBlank { summary?.agentId.orEmpty() }
                        val wsId = synchronized(session) { session.workspaceId }.ifBlank { summary?.workspaceId.orEmpty() }
                        api.listSlashCommands(origin, token, agId, wsId)
                    }
                    synchronized(session) {
                        session.skillCommands.clear()
                        session.skillCommands += skills
                    }
                    publishTimeline(session)
                }
            }
        }
    }

    private suspend fun syncConversationTimeline(id: String, forceRows: Boolean = true) {
        val summary = _state.value.conversations.find { it.id == id }
        val session = sessions.getOrPut(id) {
            TimelineSession().also {
                it.conversationId = id
                it.title = summary?.title.orEmpty()
                it.agentId = summary?.agentId.orEmpty()
                it.workspaceId = summary?.workspaceId.orEmpty()
            }
        }
        val (afterSeq, wasEmpty) = synchronized(session) {
            if (session.agentId.isBlank()) session.agentId = summary?.agentId.orEmpty()
            if (session.workspaceId.isBlank()) session.workspaceId = summary?.workspaceId.orEmpty()
            session.lastSequence to session.rows.isEmpty()
        }
        val (origin, token) = live()
        val events = withContext(Dispatchers.IO) {
            runCatching { api.offlineEvents(origin, token, id, afterSeq) }.getOrDefault(emptyList())
        }
        if (events.isNotEmpty()) {
            val latestSeq = synchronized(session) {
                EventFold.applyAll(session, events)
                session.lastSequence
            }
            withContext(Dispatchers.IO) {
                offline.save(id, latestSeq, events)
            }
        }
        if (forceRows || wasEmpty || events.isNotEmpty()) {
            val rawRows = withContext(Dispatchers.IO) {
                api.timelineRows(origin, token, id)
            }
            if (rawRows.isNotEmpty()) {
                synchronized(session) {
                    EventFold.applyTimelineRows(session, rawRows)
                }
            }
        }
        if (forceRows || wasEmpty || events.isNotEmpty()) {
            publishTimeline(session)
        }
        val needsSteeringProbe = synchronized(session) { session.inFlightTurnId != null && !session.steeringKnown }
        if (needsSteeringProbe) refreshSteeringCapability(id)
    }

    /** Reads the binding's steering capability from `conversation_detail` (no guessing from agent identity). */
    private suspend fun refreshSteeringCapability(conversationId: String) {
        val session = sessions[conversationId] ?: return
        val (origin, token) = live()
        val detail = withContext(Dispatchers.IO) {
            runCatching { api.conversationDetailLight(origin, token, conversationId) }.getOrNull()
        } ?: return
        synchronized(session) { EventFold.applyConversationDetail(session, detail) }
        publishTimeline(session)
    }

    /** Native in-flight steering. Only call when the host reported steering support. */
    fun steer(conversationId: String, text: String) {
        if (!_state.value.connection.allowsWrites || text.isBlank()) return
        val session = sessions[conversationId] ?: return send(conversationId, text)
        val turnId = synchronized(session) { session.inFlightTurnId }
        if (turnId == null || !synchronized(session) { session.canSteer }) return send(conversationId, text)
        viewModelScope.launch {
            runCatching {
                val (origin, token) = live()
                withContext(Dispatchers.IO) { api.steer(origin, token, conversationId, turnId, text) }
                syncConversationTimeline(conversationId, forceRows = true)
            }.onFailure { fail(it) }
        }
    }

    fun cancelRateLimitWait(conversationId: String) {
        if (!_state.value.connection.allowsWrites) return
        viewModelScope.launch {
            runCatching {
                val (origin, token) = live()
                withContext(Dispatchers.IO) { api.rateLimitCancelWait(origin, token, conversationId) }
                sessions[conversationId]?.let {
                    synchronized(it) { it.rateLimit = null }
                    publishTimeline(it)
                }
            }.onFailure { fail(it) }
        }
    }

    fun setRateLimitAutoResume(conversationId: String, autoResume: Boolean) {
        if (!_state.value.connection.allowsWrites) return
        viewModelScope.launch {
            runCatching {
                val (origin, token) = live()
                withContext(Dispatchers.IO) {
                    api.rateLimitUpdateAutoResume(origin, token, conversationId, autoResume)
                }
            }.onFailure { fail(it) }
        }
    }

    private suspend fun loadConversations(silent: Boolean = false) {
        if (!silent) {
            _state.update { it.copy(conversationsLoading = true) }
        }
        try {
            val (origin, token) = live()
            val listed = withContext(Dispatchers.IO) {
                api.listRecent(origin, token, _state.value.sinceDays, null)
            }
            val merged = listed.map { summary ->
                if (summary.agentId.isNotBlank()) summary
                else summary.copy(
                    agentId = sessions[summary.id]?.agentId.orEmpty().ifBlank {
                        _state.value.conversations.find { it.id == summary.id }?.agentId.orEmpty()
                    },
                )
            }
            _state.update { it.copy(conversations = merged, conversationsLoading = false, error = null) }

            if (!didSeedKnownConversations) {
                knownConversationIds.addAll(merged.map { it.id })
                didSeedKnownConversations = true
            } else {
                for (conv in merged) {
                    if (knownConversationIds.add(conv.id) && !locallyCreatedConversationIds.contains(conv.id)) {
                        val alertKey = "new_conv:${conv.id}"
                        if (notifiedEventKeys.add(alertKey)) {
                            val project = resolveProjectName(conv.workspaceId)
                            val titleText = conv.title.ifBlank { "新对话已创建，点击查看" }
                            notifyAlertIfAllowed(
                                alertKey,
                                "$project · 新会话已创建",
                                titleText,
                                conv.id,
                            )
                            presentAttentionToast(
                                CompanionAttentionToast(
                                    id = alertKey,
                                    conversationId = conv.id,
                                    workspaceId = conv.workspaceId,
                                    agentId = conv.agentId,
                                    projectName = project,
                                    title = "$project：新会话已创建",
                                    subtitle = titleText,
                                    kind = AttentionToastKind.Created,
                                ),
                            )
                        }
                    }
                }
            }

            viewModelScope.launch(Dispatchers.IO) {
                var anyChanged = false
                merged.take(6).forEach { summary ->
                    runCatching {
                        val session = sessions.getOrPut(summary.id) {
                            TimelineSession().also {
                                it.conversationId = summary.id
                                it.title = summary.title
                                it.agentId = summary.agentId
                                it.workspaceId = summary.workspaceId
                            }
                        }
                        val isFirstSnapshot = !initializedConversations.contains(summary.id)
                        val previouslyRunning = wasRunningByConversation[summary.id] ?: false
                        val afterSeq = synchronized(session) { session.lastSequence }
                        if (afterSeq == 0L || summary.status.equals("inprogress", ignoreCase = true) || previouslyRunning) {
                            val events = api.offlineEvents(origin, token, summary.id, afterSeq)
                            if (events.isNotEmpty()) {
                                synchronized(session) {
                                    EventFold.applyAll(session, events)
                                }
                                anyChanged = true
                            }
                        }
                        syncSessionAttentionAndLiveActivity(session, isFirstSnapshot = isFirstSnapshot)
                    }
                }
                if (anyChanged) {
                    rebuildInbox()
                }
            }
        } catch (error: Throwable) {
            _state.update { it.copy(conversationsLoading = false) }
            throw error
        }
    }

    private fun publishTimeline(session: TimelineSession) {
        if (currentObservedConversationId() == session.conversationId) {
            val snap = synchronized(session) { session.snapshot() }
            _state.update { if (it.timeline == snap) it else it.copy(timeline = snap) }
        }
        val isFirstSnapshot = !initializedConversations.contains(session.conversationId)
        syncSessionAttentionAndLiveActivity(session, isFirstSnapshot = isFirstSnapshot)
        rebuildInbox()
    }

    private fun resolveProjectName(workspaceId: String): String {
        val cat = _state.value.catalog ?: return "Dimo"
        val ws = cat.workspaces.find { it.id == workspaceId } ?: return "Dimo"
        return cat.projects.find { it.id == ws.projectId }?.name?.ifBlank { "Dimo" } ?: "Dimo"
    }

    fun dismissAttentionToast() {
        _state.update { it.copy(activeAttentionToast = null, attentionActionError = null) }
        syncSystemIslandOverlay()
    }

    fun dismissLiveActivityOverlay() {
        liveActivityLingerJob?.cancel()
        liveActivityLingerJob = null
        activeLiveConversationId = null
        SystemNotifier.cancelLiveTaskProgress(getApplication())
        _state.update { it.copy(liveActivity = null) }
        syncSystemIslandOverlay()
    }

    private fun presentAttentionToast(toast: CompanionAttentionToast) {
        _state.update {
            it.copy(
                activeAttentionToast = toast,
                attentionActionError = null,
            )
        }
        syncSystemIslandOverlay()
    }

    fun respondToastPermission(conversationId: String, permissionId: String, optionId: String) {
        _state.update { it.copy(attentionActionBusy = true, attentionActionError = null) }
        syncSystemIslandOverlay()
        respondPermission(conversationId, permissionId, optionId) {
            _state.update {
                it.copy(
                    attentionActionBusy = false,
                    activeAttentionToast = null,
                    attentionActionError = null,
                )
            }
            syncSystemIslandOverlay()
        }
    }

    fun respondToastQuestion(
        conversationId: String,
        question: PendingQuestion,
        choice: QuestionChoice?,
        fallbackText: String?,
    ) {
        _state.update { it.copy(attentionActionBusy = true, attentionActionError = null) }
        syncSystemIslandOverlay()
        val forms = QuestionForm.questions(question)
        val payload = when {
            choice != null -> {
                val first = forms.firstOrNull()
                val answers = if (first != null) {
                    mapOf(first.id to QuestionAnswer(selected = listOf(choice.value), customText = ""))
                } else emptyMap()
                QuestionForm.content(question, forms, answers)
            }
            !fallbackText.isNullOrBlank() -> {
                val first = forms.firstOrNull()
                val answers = if (first != null) {
                    mapOf(first.id to QuestionAnswer(selected = emptyList(), customText = fallbackText))
                } else emptyMap()
                QuestionForm.content(question, forms, answers)
            }
            else -> null
        }
        respondQuestionContent(conversationId, question.id, payload) {
            _state.update {
                it.copy(
                    attentionActionBusy = false,
                    activeAttentionToast = null,
                    attentionActionError = null,
                )
            }
            syncSystemIslandOverlay()
        }
    }

    fun sendToastQuickReply(toast: CompanionAttentionToast, text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        if (toast.kind is AttentionToastKind.Question) {
            respondToastQuestion(toast.conversationId, toast.kind.question, null, trimmed)
            return
        }
        if (toast.kind is AttentionToastKind.Permission) {
            val allowOpt = toast.kind.prompt.resolveAllowOption(PermissionAllowScope.Once)
                ?: toast.kind.prompt.options.firstOrNull()
            if (allowOpt != null) {
                respondPermission(toast.conversationId, toast.kind.prompt.id, allowOpt.id)
            }
        }
        dismissAttentionToast()
        send(toast.conversationId, trimmed)
    }

    fun handleSystemNotificationAction(
        actionKind: String,
        conversationId: String,
        targetId: String,
        optionId: String,
    ) {
        if (conversationId.isBlank()) return
        when (actionKind) {
            "perm_allow", "perm_reject" -> {
                if (targetId.isNotBlank()) {
                    respondPermission(conversationId, targetId, optionId.ifBlank { null })
                    dismissAttentionToast()
                }
            }
            "question_confirm" -> {
                val q = sessions[conversationId]?.pendingQuestion
                if (q != null) {
                    val firstChoice = QuestionForm.questions(q).firstOrNull()?.options?.firstOrNull()
                    respondToastQuestion(
                        conversationId,
                        q,
                        firstChoice,
                        if (firstChoice == null) "Yes" else null,
                    )
                } else if (targetId.isNotBlank()) {
                    approve(
                        PendingItem(
                            conversationId = conversationId,
                            conversationTitle = "",
                            kind = dev.vibex.companion.PendingKind.Question,
                            id = targetId,
                            title = "",
                            body = "",
                            options = emptyList(),
                            rowId = "",
                        ),
                        optionId.ifBlank { "Yes" },
                    )
                }
            }
            "question_reject" -> {
                if (targetId.isNotBlank()) {
                    respondQuestionContent(conversationId, targetId, null)
                    dismissAttentionToast()
                }
            }
            else -> openConversation(conversationId)
        }
    }

    private fun syncSessionAttentionAndLiveActivity(
        session: TimelineSession,
        isFirstSnapshot: Boolean = false,
    ) {
        val convId = session.conversationId.ifBlank { return }
        val snap = synchronized(session) {
            val isTurnRunning = session.inFlightTurnId != null
            val perm = session.permissionPrompt
            val quest = session.pendingQuestion
            val tasks = session.planTasks.toList()
            val rows = session.rows.toList()
            val title = session.title.ifBlank {
                _state.value.conversations.find { it.id == convId }?.title.orEmpty()
            }.ifBlank { "未命名对话" }
            val wsId = session.workspaceId.ifBlank {
                _state.value.conversations.find { it.id == convId }?.workspaceId.orEmpty()
            }
            val agId = session.agentId.ifBlank {
                _state.value.conversations.find { it.id == convId }?.agentId.orEmpty()
            }
            Triple(isTurnRunning, perm to quest, Triple(tasks, rows, Triple(title, wsId, agId)))
        }

        val isTurnRunning = snap.first
        val (perm, quest) = snap.second
        val (tasks, rows, meta) = snap.third
        val (sessionTitle, wsId, agId) = meta
        val project = resolveProjectName(wsId)

        val previouslyRunning = wasRunningByConversation.put(convId, isTurnRunning) ?: false
        initializedConversations.add(convId)

        // 1. Permission Prompt Attention Toast & System Notification with Action Buttons
        if (perm != null) {
            val eventKey = "perm:$convId:${perm.id}"
            if (notifiedEventKeys.add(eventKey)) {
                val subtitle = perm.command ?: perm.displaySubtitle ?: perm.displayHeading
                val allowOnce = perm.resolveAllowOption(PermissionAllowScope.Once)
                val allowSession = perm.resolveAllowOption(PermissionAllowScope.Session)
                val reject = perm.rejectOption
                val sysActions = buildList {
                    if (allowOnce != null) {
                        add(SystemNotificationAction("允许本次", "perm_allow", convId, perm.id, allowOnce.id))
                    }
                    if (allowSession != null && allowSession.id != allowOnce?.id) {
                        add(SystemNotificationAction("本会话允许", "perm_allow", convId, perm.id, allowSession.id))
                    }
                    if (reject != null) {
                        add(SystemNotificationAction("拒绝", "perm_reject", convId, perm.id, reject.id))
                    }
                }
                notifyAlertIfAllowed(
                    eventKey,
                    "$project：需要批准操作权限",
                    "$sessionTitle · $subtitle",
                    convId,
                    actions = sysActions,
                )
                presentAttentionToast(
                    CompanionAttentionToast(
                        id = eventKey,
                        conversationId = convId,
                        workspaceId = wsId,
                        agentId = agId,
                        projectName = project,
                        title = "$project：需要批准操作权限",
                        subtitle = "$sessionTitle · $subtitle",
                        kind = AttentionToastKind.Permission(perm),
                    ),
                )
            }
        }

        // 2. Question Prompt Attention Toast & System Notification with Action Buttons
        if (quest != null) {
            val eventKey = "question:$convId:${quest.id}"
            if (notifiedEventKeys.add(eventKey)) {
                val qText = quest.prompt.ifBlank { "Agent 需要你确认下一步方案" }
                val sysActions = listOf(
                    SystemNotificationAction("批准执行", "question_confirm", convId, quest.id, "Yes"),
                    SystemNotificationAction("拒绝", "question_reject", convId, quest.id, ""),
                )
                notifyAlertIfAllowed(
                    eventKey,
                    "$project：等待你的回答",
                    "$sessionTitle · $qText",
                    convId,
                    actions = sysActions,
                )
                presentAttentionToast(
                    CompanionAttentionToast(
                        id = eventKey,
                        conversationId = convId,
                        workspaceId = wsId,
                        agentId = agId,
                        projectName = project,
                        title = "$project：等待你的回答",
                        subtitle = "$sessionTitle · $qText",
                        kind = AttentionToastKind.Question(quest),
                    ),
                )
            }
        }

        // 3. Turn Transition: Running -> Completed / Failed (for background & foreground sessions)
        if (!isFirstSnapshot && previouslyRunning && !isTurnRunning && perm == null && quest == null) {
            val lastRow = rows.lastOrNull()
            val eventKey = "done:$convId:${session.lastSequence}:${rows.size}"
            if (notifiedEventKeys.add(eventKey)) {
                if (lastRow?.kind == "turn_failed") {
                    val errText = lastRow.body.ifBlank { sessionTitle }
                    notifyAlertIfAllowed(
                        eventKey,
                        "$project · 会话执行异常",
                        errText,
                        convId,
                    )
                    presentAttentionToast(
                        CompanionAttentionToast(
                            id = eventKey,
                            conversationId = convId,
                            workspaceId = wsId,
                            agentId = agId,
                            projectName = project,
                            title = "$project：会话执行异常",
                            subtitle = errText,
                            kind = AttentionToastKind.Failed(errText),
                        ),
                    )
                    finishLiveActivity(convId, failedMessage = errText)
                } else {
                    notifyAlertIfAllowed(
                        eventKey,
                        "$project · 会话已完成",
                        sessionTitle,
                        convId,
                    )
                    presentAttentionToast(
                        CompanionAttentionToast(
                            id = eventKey,
                            conversationId = convId,
                            workspaceId = wsId,
                            agentId = agId,
                            projectName = project,
                            title = "$project：会话已完成",
                            subtitle = sessionTitle,
                            kind = AttentionToastKind.Completed,
                        ),
                    )
                    finishLiveActivity(convId, failedMessage = null)
                }
            }
        }

        // 4. Sync Dynamic Island & Live Progress Notification
        val completedTasks = tasks.count { it.status == PlanTask.Status.Completed }
        val planActive = tasks.isNotEmpty() && completedTasks < tasks.size
        val hasPendingApproval = perm != null || quest != null
        val effectivelyActive = isTurnRunning || planActive || hasPendingApproval

        if (effectivelyActive) {
            liveActivityLingerJob?.cancel()
            liveActivityLingerJob = null
            activeLiveConversationId = convId
            val startedAtMs = liveRunStartMsByConversation.getOrPut(convId) { System.currentTimeMillis() }

            val latestToolRow = rows.lastOrNull { it.kind == "tool" }
            val stepCount = rows.count { it.kind == "tool" }
            val hasThinking = rows.any { it.kind == "reasoning" && it.body.isNotBlank() }
            val hasTextOutput = rows.lastOrNull()?.kind == "assistant"
            val approvalSummary = perm?.let { it.command ?: it.displaySubtitle ?: it.displayHeading }
                ?: quest?.prompt?.takeIf { it.isNotBlank() }

            val resolved = resolveHumanStage(
                tasks = tasks,
                completed = completedTasks,
                planActive = planActive,
                latestToolName = latestToolRow?.toolName?.ifBlank { latestToolRow.title },
                stepCount = stepCount,
                hasThinking = hasThinking,
                hasTextOutput = hasTextOutput,
                hasPendingApproval = hasPendingApproval,
                approvalSummary = approvalSummary,
            )

            val prevPeak = livePeakProgressByConversation[convId] ?: 0.12f
            val nextPeak = maxOf(prevPeak, resolved.progress)
            livePeakProgressByConversation[convId] = nextPeak
            val smoothProgress = if (planActive) resolved.progress else nextPeak

            val liveState = TaskLiveActivityState(
                conversationId = convId,
                projectName = project,
                conversationTitle = sessionTitle,
                phase = resolved.phase,
                stageTitle = resolved.stageTitle,
                stageSubtitle = resolved.stageSubtitle,
                progress = smoothProgress.coerceIn(0.10f, 0.96f),
                completed = if (planActive) completedTasks else 0,
                total = if (planActive) tasks.size else 0,
                stepCount = maxOf(stepCount, completedTasks),
                isRunning = isTurnRunning || hasPendingApproval,
                startedAtMs = startedAtMs,
            )

            _state.update { if (it.liveActivity == liveState) it else it.copy(liveActivity = liveState) }
            SystemNotifier.notifyLiveTaskProgress(getApplication(), liveState)
            syncSystemIslandOverlay()
        } else if (activeLiveConversationId == convId && liveActivityLingerJob == null) {
            finishLiveActivity(convId, failedMessage = null)
        }
    }

    private fun finishLiveActivity(conversationId: String, failedMessage: String?) {
        val current = _state.value.liveActivity
        if (current == null || current.conversationId != conversationId) return
        if (!current.isRunning && liveActivityLingerJob != null) return

        liveRunStartMsByConversation.remove(conversationId)
        livePeakProgressByConversation.remove(conversationId)

        val doneState = if (failedMessage != null) {
            current.copy(
                phase = VibeXActivityPhase.Failed,
                stageTitle = "执行中断",
                stageSubtitle = failedMessage,
                isRunning = false,
            )
        } else {
            current.copy(
                phase = VibeXActivityPhase.Completed,
                stageTitle = "任务已完成",
                stageSubtitle = "全部开发步骤已执行完毕，点击查看结果",
                progress = 1.0f,
                completed = if (current.total > 0) current.total else current.completed,
                isRunning = false,
            )
        }

        _state.update { it.copy(liveActivity = doneState) }
        SystemNotifier.notifyLiveTaskProgress(getApplication(), doneState)
        syncSystemIslandOverlay()

        liveActivityLingerJob?.cancel()
        liveActivityLingerJob = viewModelScope.launch {
            delay(20_000L)
            if (activeLiveConversationId == conversationId) {
                activeLiveConversationId = null
                _state.update { it.copy(liveActivity = null) }
                SystemNotifier.cancelLiveTaskProgress(getApplication())
                syncSystemIslandOverlay()
            }
        }
    }

    private data class ResolvedStage(
        val phase: VibeXActivityPhase,
        val stageTitle: String,
        val stageSubtitle: String,
        val progress: Float,
    )

    private fun resolveHumanStage(
        tasks: List<PlanTask>,
        completed: Int,
        planActive: Boolean,
        latestToolName: String?,
        stepCount: Int,
        hasThinking: Boolean,
        hasTextOutput: Boolean,
        hasPendingApproval: Boolean,
        approvalSummary: String?,
    ): ResolvedStage {
        val baseProgress: Float = if (planActive && tasks.isNotEmpty()) {
            val raw = completed.toFloat() / tasks.size.toFloat()
            raw.coerceIn(0.15f, 0.94f)
        } else {
            val stepFactor = (1.0 - kotlin.math.exp(-maxOf(1, stepCount).toDouble() * 0.22)).toFloat()
            (0.16f + stepFactor * 0.74f).coerceAtMost(0.92f)
        }

        if (hasPendingApproval) {
            return ResolvedStage(
                phase = VibeXActivityPhase.WaitingInput,
                stageTitle = "等待你确认",
                stageSubtitle = approvalSummary ?: "需要批准操作权限或确认执行方案",
                progress = maxOf(baseProgress, 0.55f),
            )
        }

        val tool = latestToolName?.lowercase().orEmpty()
        if (tool.isNotEmpty()) {
            if (
                tool.contains("edit") || tool.contains("write") || tool.contains("patch") ||
                tool.contains("create") || tool.contains("replace")
            ) {
                return ResolvedStage(
                    phase = VibeXActivityPhase.Developing,
                    stageTitle = "代码开发中",
                    stageSubtitle = "正在编写与修改项目模块",
                    progress = maxOf(baseProgress, 0.58f),
                )
            }
            if (
                tool.contains("bash") || tool.contains("exec") || tool.contains("run") ||
                tool.contains("shell") || tool.contains("terminal") || tool.contains("test") ||
                tool.contains("check") || tool.contains("build")
            ) {
                return ResolvedStage(
                    phase = VibeXActivityPhase.Verifying,
                    stageTitle = "调试验证中",
                    stageSubtitle = "正在执行构建或测试验证",
                    progress = maxOf(baseProgress, 0.74f),
                )
            }
            if (
                tool.contains("read") || tool.contains("search") || tool.contains("grep") ||
                tool.contains("find") || tool.contains("list") || tool.contains("view") ||
                tool.contains("tree") || tool.contains("glob")
            ) {
                return ResolvedStage(
                    phase = VibeXActivityPhase.Exploring,
                    stageTitle = "查阅项目中",
                    stageSubtitle = "正在检索项目结构与依赖关系",
                    progress = maxOf(baseProgress, 0.36f),
                )
            }
            return ResolvedStage(
                phase = VibeXActivityPhase.Developing,
                stageTitle = "代码开发中",
                stageSubtitle = "正在调用研发工具推进任务",
                progress = maxOf(baseProgress, 0.50f),
            )
        }

        if (hasTextOutput) {
            return ResolvedStage(
                phase = VibeXActivityPhase.Summarizing,
                stageTitle = "整理回复中",
                stageSubtitle = "正在生成总结与解决方案",
                progress = maxOf(baseProgress, 0.88f),
            )
        }

        if (hasThinking) {
            return ResolvedStage(
                phase = VibeXActivityPhase.Thinking,
                stageTitle = "思考规划中",
                stageSubtitle = "正在分析需求与梳理实现路径",
                progress = maxOf(baseProgress, 0.24f),
            )
        }

        return ResolvedStage(
            phase = VibeXActivityPhase.Thinking,
            stageTitle = "准备执行中",
            stageSubtitle = "Dimo 正在同步工作区状态",
            progress = 0.16f,
        )
    }

    private fun rebuildInbox() {
        val items = sessions.values.flatMap { session ->
            synchronized(session) { EventFold.pendingItems(session) }
        }
        _state.update { if (it.inbox == items) it else it.copy(inbox = items) }
    }

    private fun upsertProfile(profile: HostProfile, selected: Boolean) {
        val rest = _state.value.profiles.filterNot { it.hostId == profile.hostId } + profile
        val selectedId = if (selected) profile.hostId else _state.value.selectedHostId
        persist { it.copy(selectedHostId = selectedId, profiles = rest) }
        _state.update { it.copy(profiles = rest, selectedHostId = selectedId) }
        if (_state.value.accountSignedIn) {
            pushLocalHostsToAccount()
        }
    }

    fun openAccountSitePath(path: String) {
        val clean = if (path.startsWith("/")) path else "/$path"
        val url = "${VibeXAccountRepository.SITE_BASE_URL}$clean"
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            getApplication<Application>().startActivity(intent)
        }
    }

    fun signInWithPassword(login: String, password: String) =
        runAccountSignIn { accountRepo.signInWithPassword(login, password) }

    fun signInWithCode(login: String, code: String) =
        runAccountSignIn { accountRepo.signInWithCode(login, code) }

    fun sendLoginCode(target: String) {
        if (_state.value.accountSendingCode) return
        viewModelScope.launch {
            _state.update { it.copy(accountSendingCode = true, accountError = null) }
            runCatching { accountRepo.sendLoginCode(target) }
                .onSuccess { cooldown ->
                    _state.update {
                        it.copy(
                            accountSendingCode = false,
                            accountCodeSent = true,
                            accountCodeResendAtMs = System.currentTimeMillis() + cooldown * 1000L,
                        )
                    }
                }
                .onFailure { err ->
                    val retryAfter = (err as? VibeXAccountException)?.retryAfter
                    _state.update {
                        it.copy(
                            accountSendingCode = false,
                            accountError = loginErrorMessage(err),
                            accountCodeResendAtMs = retryAfter?.let { s -> System.currentTimeMillis() + s * 1000L }
                                ?: it.accountCodeResendAtMs,
                        )
                    }
                }
        }
    }

    /**
     * Starts a device login, then hands the provider sign-in page to [openUrl] (an in-app browser tab); the site
     * lands on its authorize page, and the app returns to the foreground once the user approves there.
     */
    fun startOAuthLogin(provider: String, openUrl: (String) -> Unit) {
        if (_state.value.accountSigningIn) return
        accountLoginPollJob?.cancel()
        viewModelScope.launch {
            _state.update { it.copy(accountSigningIn = true, accountError = null) }
            runCatching { accountRepo.startDeviceLogin() }
                .onSuccess { login ->
                    _state.update { it.copy(accountSigningIn = false) }
                    openUrl(AccountAuthRequests.oauthStartUrl(VibeXAccountRepository.SITE_BASE_URL, provider, login.verifyUrl))
                    pollOAuthLogin(login)
                }
                .onFailure { err ->
                    _state.update { it.copy(accountSigningIn = false, accountError = loginErrorMessage(err)) }
                }
        }
    }

    /** Shows the login screen from Settings while a paired computer keeps the app usable. */
    fun requestAccountLogin() = setAccountLoginRequested(true)

    fun dismissAccountLogin() {
        setAccountLoginRequested(false)
        _state.update { it.copy(accountError = null) }
    }

    private fun runAccountSignIn(signIn: suspend () -> Unit) {
        if (_state.value.accountSigningIn) return
        accountLoginPollJob?.cancel()
        viewModelScope.launch {
            _state.update { it.copy(accountSigningIn = true, accountError = null) }
            runCatching { signIn() }
                .onSuccess { completeAccountLogin() }
                .onFailure { err ->
                    _state.update { it.copy(accountSigningIn = false, accountError = loginErrorMessage(err)) }
                }
        }
    }

    /** Polls silently until the request expires: an unapproved tab just leaves the user on the login form. */
    private fun pollOAuthLogin(login: VibeXDeviceLogin) {
        val expiresAtMs = System.currentTimeMillis() + login.expiresIn.coerceAtLeast(30) * 1000L
        accountLoginPollJob = viewModelScope.launch {
            while (isActive && System.currentTimeMillis() < expiresAtMs) {
                delay(login.interval * 1000L)
                val approved = try {
                    accountRepo.pollDeviceLogin(login)
                } catch (err: VibeXAccountException) {
                    if (err.code == "network") false else return@launch
                }
                if (approved) {
                    completeAccountLogin()
                    bringAppToForeground()
                    return@launch
                }
            }
        }
    }

    private fun completeAccountLogin() {
        setAccountLoginRequested(false)
        _state.update {
            it.copy(
                accountSignedIn = true,
                accountSigningIn = false,
                accountCodeSent = false,
                accountCodeResendAtMs = 0L,
                accountError = null,
                desktopConnect = null,
                isAutoConnectingInBackground = it.connection != ConnectionState.Online,
                autoConnectingHostName = null,
            )
        }
        refreshAccount(justLoggedIn = true)
        discoverHosts()
    }

    /** Clearing the task above MainActivity closes the sign-in browser tab. */
    private fun bringAppToForeground() {
        val app = getApplication<Application>()
        runCatching {
            app.startActivity(
                Intent(app, MainActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP,
                ),
            )
        }
    }

    private fun loginErrorMessage(err: Throwable): String =
        if (err is VibeXAccountException) AccountAuthErrors.message(err.code, err.fields) else AccountAuthErrors.FALLBACK

    fun signOutAccount() {
        if (_state.value.accountSigningOut) return
        accountLoginPollJob?.cancel()
        accountLoginPollJob = null
        connectPollJob?.cancel()
        lastPushedSavedHostsSignature = null
        rawAccountDesktops = emptyList()
        removedAccountHostIds.clear()
        viewModelScope.launch {
            _state.update { it.copy(accountSigningOut = true) }
            accountRepo.signOut()
            setAccountLoginRequested(true)
            _state.update {
                it.copy(
                    accountSignedIn = false,
                    accountOverview = null,
                    accountDesktops = emptyList(),
                    accountSavedHosts = emptyList(),
                    accountSigningOut = false,
                    accountError = null,
                    desktopConnect = null,
                )
            }
        }
    }

    /** Keeps the login screen up after an explicit sign-out, even while a paired computer remains. */
    private fun setAccountLoginRequested(requested: Boolean) {
        prefs.edit().putBoolean(PREF_ACCOUNT_LOGIN_REQUESTED, requested).apply()
        _state.update { it.copy(accountLoginRequested = requested) }
    }

    fun refreshAccount(justLoggedIn: Boolean = false) {
        if (accountRepo.getToken() == null) {
            _state.update {
                it.copy(
                    accountSignedIn = false,
                    accountOverview = null,
                    desktopConnect = null,
                    isAutoConnectingInBackground = false,
                    autoConnectingHostName = null,
                )
            }
            return
        }
        viewModelScope.launch {
            _state.update {
                it.copy(
                    accountSignedIn = true,
                    accountLoading = it.accountOverview == null,
                    accountError = null,
                )
            }
            runCatching { accountRepo.fetchOverview() }
                .onSuccess { overview ->
                    _state.update {
                        it.copy(
                            accountSignedIn = true,
                            accountOverview = overview,
                            accountLoading = false,
                            accountError = null,
                        )
                    }
                    syncAccountHosts(forcePush = true, justLoggedIn = justLoggedIn)
                }
                .onFailure { err ->
                    if (err is VibeXAccountException && err.code == "signed_out") {
                        rawAccountDesktops = emptyList()
                        removedAccountHostIds.clear()
                        _state.update {
                            it.copy(
                                accountSignedIn = false,
                                accountOverview = null,
                                accountDesktops = emptyList(),
                                accountSavedHosts = emptyList(),
                                accountLoading = false,
                                desktopConnect = null,
                                isAutoConnectingInBackground = false,
                                autoConnectingHostName = null,
                            )
                        }
                    } else {
                        _state.update {
                            val sheet = it.desktopConnect?.takeIf { s -> s.stage == DesktopConnectStage.Syncing }
                                ?.copy(stage = DesktopConnectStage.Failed(DESKTOP_SYNC_FAILED, retryTarget = null))
                            it.copy(
                                accountLoading = false,
                                accountError = describeAccountError(err),
                                desktopConnect = sheet ?: it.desktopConnect,
                                isAutoConnectingInBackground = false,
                                autoConnectingHostName = null,
                            )
                        }
                    }
                }
        }
    }

    private fun savedHostsSignature(items: List<VibeXSyncableHostProfile>): String =
        items
            .map { p ->
                val rawId = AccountDesktops.rawHostId(p.hostId.ifBlank { p.profileId })
                val devId = p.deviceId.ifBlank { rawId }
                "$rawId|$devId|${p.accessToken}"
            }
            .sorted()
            .joinToString("\n")

    fun syncAccountHosts(forcePush: Boolean = false, justLoggedIn: Boolean = false) {
        if (accountRepo.getToken() == null) return
        viewModelScope.launch {
            _state.update { it.copy(accountSyncingHosts = true) }
            val relayBase = currentAccountRelayBase()
            val probedDesktops = runCatching { accountRepo.fetchProbedDesktops(relayBase = relayBase) }
            val remoteSaved = runCatching { accountRepo.fetchSavedHosts() }.getOrDefault(emptyList())
            mergeRemoteAccountProfiles(remoteSaved)
            probedDesktops.getOrNull()?.let { rawAccountDesktops = it }
            val localExport = exportSyncableProfiles()
            val localSig = savedHostsSignature(localExport)
            val remoteSig = savedHostsSignature(remoteSaved)
            val shouldPush = localExport.isNotEmpty() &&
                localSig != remoteSig &&
                (forcePush || localSig != lastPushedSavedHostsSignature)
            val finalSaved = if (shouldPush) {
                runCatching { accountRepo.putSavedHosts(localExport) }
                    .onSuccess { lastPushedSavedHostsSignature = localSig }
                    .getOrDefault(remoteSaved)
            } else {
                if (localExport.isNotEmpty() && localSig == remoteSig) {
                    lastPushedSavedHostsSignature = localSig
                }
                remoteSaved
            }
            var autoConnectDesktop: AccountDesktop? = null
            _state.update { current ->
                val listed = probedDesktops.map { probed ->
                    filterAndDeduplicateAccountDesktops(
                        source = probed,
                        hosts = current.discoveredHosts,
                        profileList = current.profiles,
                    )
                }.getOrDefault(current.accountDesktops)
                val shouldAutoConnectSingle = listed.size == 1 &&
                    current.connection != ConnectionState.Online &&
                    current.desktopConnect == null &&
                    (justLoggedIn || (!didAttemptInitialAccountAutoConnect && current.profiles.isEmpty() && current.autoConnect))
                if (shouldAutoConnectSingle) {
                    didAttemptInitialAccountAutoConnect = true
                    autoConnectDesktop = listed.single()
                }
                val sheet = when {
                    current.desktopConnect?.stage == DesktopConnectStage.Syncing -> {
                        if (probedDesktops.isSuccess) {
                            current.desktopConnect.copy(
                                stage = DesktopConnectStage.Choosing,
                                selectedHostId = listed.firstOrNull()?.hostId,
                            )
                        } else {
                            current.desktopConnect.copy(
                                stage = DesktopConnectStage.Failed(DESKTOP_SYNC_FAILED, retryTarget = null),
                            )
                        }
                    }
                    justLoggedIn && autoConnectDesktop == null && current.connection != ConnectionState.Online -> {
                        DesktopConnectSheet(
                            stage = if (probedDesktops.isSuccess) {
                                DesktopConnectStage.Choosing
                            } else {
                                DesktopConnectStage.Failed(DESKTOP_SYNC_FAILED, retryTarget = null)
                            },
                            selectedHostId = listed.firstOrNull()?.hostId,
                        )
                    }
                    current.desktopConnect != null -> {
                        val curSel = current.desktopConnect.selectedHostId
                        val nextSel = if (curSel == null || listed.none { it.hostId == curSel }) {
                            listed.firstOrNull()?.hostId
                        } else {
                            curSel
                        }
                        current.desktopConnect.copy(selectedHostId = nextSel)
                    }
                    else -> current.desktopConnect
                }
                current.copy(
                    accountDesktops = listed,
                    accountSavedHosts = finalSaved,
                    accountSyncingHosts = false,
                    desktopConnect = sheet,
                    isAutoConnectingInBackground = if (autoConnectDesktop != null) true else false,
                    autoConnectingHostName = autoConnectDesktop?.displayName,
                )
            }
            autoConnectDesktop?.let { desktop ->
                connectDesktopTarget(
                    target = DesktopConnectTarget.Account(desktop),
                    silentUntilNeeded = true,
                )
            }
        }
    }

    private fun pushLocalHostsToAccount() {
        if (accountRepo.getToken() == null) return
        viewModelScope.launch {
            val localExport = exportSyncableProfiles()
            if (localExport.isEmpty()) return@launch
            val signature = savedHostsSignature(localExport)
            if (signature == lastPushedSavedHostsSignature) return@launch
            runCatching { accountRepo.putSavedHosts(localExport) }.onSuccess { saved ->
                lastPushedSavedHostsSignature = signature
                _state.update { it.copy(accountSavedHosts = saved) }
            }
        }
    }

    private fun mergeRemoteAccountProfiles(remoteSaved: List<VibeXSyncableHostProfile>) {
        val relayBase = PairingClient.DEFAULT_OFFICIAL_RELAY_BASE.trimEnd('/')
        val currentList = _state.value.profiles.toMutableList()
        var didChange = false

        for (i in currentList.indices) {
            val migrated = migrateProfileOrigins(currentList[i])
            if (migrated != currentList[i]) {
                currentList[i] = migrated
                didChange = true
            }
        }

        for (remote in remoteSaved) {
            if (remote.accessToken.isBlank()) continue
            val cleanHostId = AccountDesktops.rawHostId(remote.hostId.ifBlank { remote.profileId })
            if (cleanHostId.isBlank() || AccountDesktops.isPlaceholderHostId(cleanHostId)) continue
            var targetOrigin = PairingClient.migrateLegacyRelayOrigin(remote.origin.trim().trimEnd('/'))
            if (
                (targetOrigin.isBlank() || targetOrigin.contains("127.0.0.1") || targetOrigin.contains("localhost")) &&
                remote.hostId.isNotBlank() &&
                relayBase.isNotEmpty()
            ) {
                targetOrigin = "$relayBase/t/${AccountDesktops.rawHostId(remote.hostId)}"
            }
            targetOrigin = PairingClient.migrateLegacyRelayOrigin(targetOrigin)
            if (targetOrigin.isBlank()) continue
            val exists = currentList.any {
                AccountDesktops.rawHostId(it.hostId) == cleanHostId ||
                    it.lastSuccessOrigin == targetOrigin ||
                    it.reachability.any { r -> r.origin == targetOrigin }
            }
            if (!exists) {
                credentials.put(cleanHostId, remote.accessToken)
                currentList += HostProfile(
                    hostId = cleanHostId,
                    name = remote.name.takeUnless { AccountDesktops.isGenericHostName(it) } ?: "Dimo 电脑",
                    deviceId = remote.deviceId.ifBlank { remote.profileId },
                    reachability = listOf(StoredReachability(targetOrigin, "published")),
                    lastSuccessOrigin = targetOrigin,
                    lastSyncAt = System.currentTimeMillis(),
                )
                didChange = true
            }
        }

        if (didChange) {
            val selectedId = _state.value.selectedHostId ?: currentList.firstOrNull()?.hostId
            persist { it.copy(selectedHostId = selectedId, profiles = currentList) }
            _state.update { it.copy(profiles = currentList, selectedHostId = selectedId) }
        }
    }

    private fun exportSyncableProfiles(): List<VibeXSyncableHostProfile> {
        val nowIso = Instant.now().toString()
        val byRawHostId = LinkedHashMap<String, Pair<Long, VibeXSyncableHostProfile>>()
        for (profile in _state.value.profiles) {
            val token = credentials.get(profile.hostId)?.takeIf { it.isNotBlank() } ?: continue
            val rawOrigin = profile.lastSuccessOrigin
                ?: profile.reachability.firstOrNull()?.origin
                ?: continue
            val origin = PairingClient.migrateLegacyRelayOrigin(rawOrigin)
            val rawHostId = AccountDesktops.rawHostId(profile.hostId)
            if (rawHostId.isBlank() || AccountDesktops.isPlaceholderHostId(rawHostId)) continue
            val devId = profile.deviceId.ifBlank { rawHostId }
            val syncable = VibeXSyncableHostProfile(
                syncKey = rawHostId,
                profileId = devId,
                hostId = rawHostId,
                name = profile.name,
                origin = origin,
                provisionKind = "http",
                deviceId = devId,
                accessToken = token,
                lastConnectedAt = nowIso,
                updatedAt = nowIso,
            )
            val syncTs = profile.lastSyncAt ?: 0L
            val prev = byRawHostId[rawHostId]
            if (prev == null || syncTs >= prev.first) {
                byRawHostId[rawHostId] = syncTs to syncable
            }
        }
        return byRawHostId.values.map { it.second }
    }

    private fun describeAccountError(err: Throwable): String {
        if (err is VibeXAccountException) {
            return when (err.code) {
                "network" -> "无法连接到 Dimo 账号服务，请检查网络后重试"
                "signed_out" -> "登录状态已失效，请重新登录"
                else -> "账号服务请求失败（${err.code}）"
            }
        }
        return err.message ?: "账号请求失败"
    }

    private fun persist(transform: (StoredState) -> StoredState) {
        val cur = _state.value
        val next = transform(
            StoredState(
                selectedHostId = cur.selectedHostId,
                profiles = cur.profiles,
                appearance = cur.appearance,
                streamDisplay = cur.streamDisplay,
                accent = cur.accent,
                language = cur.language,
                confirmHighRiskApproval = cur.confirmHighRiskApproval,
                muteForegroundNotifications = cur.muteForegroundNotifications,
                customRelayOrigin = cur.customRelayOrigin,
            ),
        )
        viewModelScope.launch(Dispatchers.IO) {
            profiles.save(next)
        }
    }

    private fun selectedProfile(): HostProfile? =
        _state.value.profiles.find { it.hostId == _state.value.selectedHostId }

    private fun selectedConversation(id: String) = _state.value.conversations.find { it.id == id }

    private fun live(): Pair<HostOrigin, String> {
        val profile = selectedProfile() ?: error("没有已选 Host")
        val origin = _state.value.activeOrigin ?: profile.lastSuccessOrigin ?: error("没有可用地址")
        val token = credentials.get(profile.hostId) ?: throw AuthRequiredException()
        return HostOrigin.parse(origin) to token
    }

    fun activeWorkspaceIdForProject(projectId: String?): String {
        val state = _state.value
        val pid = projectId ?: state.selectedProjectId ?: state.catalog?.projects?.firstOrNull()?.id
        return state.catalog?.workspaces.orEmpty()
            .firstOrNull { pid == null || it.projectId == pid }?.id
            ?: state.conversations.firstOrNull()?.workspaceId.orEmpty()
    }

    suspend fun fetchKanbanSessions(projectId: String?): List<KanbanSessionSummary> {
        val (origin, token) = live()
        val catalog = _state.value.catalog ?: withContext(Dispatchers.IO) { api.catalog(origin, token) }
        val wsIds = if (!projectId.isNullOrBlank()) {
            catalog.workspaces.filter { it.projectId.equals(projectId, ignoreCase = true) }.map { it.id }
        } else {
            catalog.workspaces.map { it.id }
        }
        return withContext(Dispatchers.IO) {
            api.kanbanAllSessions(origin, token, wsIds)
        }
    }

    suspend fun fetchMonitorPreview(sessionId: String): String? {
        val (origin, token) = live()
        return withContext(Dispatchers.IO) {
            val rows = runCatching { api.timelineRows(origin, token, sessionId) }.getOrNull().orEmpty()
            val temp = TimelineSession().also { it.conversationId = sessionId }
            EventFold.applyTimelineRows(temp, rows)
            temp.rows.lastOrNull { it.body.isNotBlank() }?.body
        }
    }

    suspend fun mutateKanbanSessionStatus(sessionId: String, status: KanbanSessionStatus) {
        val (origin, token) = live()
        withContext(Dispatchers.IO) { api.updateKanbanSessionStatus(origin, token, sessionId, status) }
        runCatching { loadConversations() }
    }

    suspend fun mutateKanbanSessionPinned(sessionId: String, pinned: Boolean) {
        val (origin, token) = live()
        withContext(Dispatchers.IO) { api.setKanbanSessionPinned(origin, token, sessionId, pinned) }
        runCatching { loadConversations() }
    }

    suspend fun mutateKanbanSessionRename(sessionId: String, name: String?) {
        val (origin, token) = live()
        withContext(Dispatchers.IO) { api.renameKanbanSession(origin, token, sessionId, name) }
        runCatching { loadConversations() }
    }

    suspend fun mutateKanbanSessionDelete(sessionId: String) {
        val (origin, token) = live()
        withContext(Dispatchers.IO) { api.deleteKanbanSession(origin, token, sessionId) }
        runCatching { loadConversations() }
    }

    suspend fun mutateKanbanSessionViewed(sessionId: String) {
        val (origin, token) = live()
        withContext(Dispatchers.IO) { api.markKanbanSessionViewed(origin, token, sessionId) }
    }

    suspend fun mutateKanbanSessionFork(sessionId: String): String? {
        val (origin, token) = live()
        val forkedId = withContext(Dispatchers.IO) { api.forkKanbanConversation(origin, token, sessionId) }
        runCatching { loadConversations() }
        return forkedId
    }

    suspend fun fetchUsageStatistics(
        scope: String,
        projectId: String?,
        dateRange: UsageDateRange,
    ): ProjectUsageStatistics {
        val (origin, token) = live()
        return withContext(Dispatchers.IO) {
            api.projectUsageStatistics(origin, token, scope, projectId, dateRange)
        }
    }

    suspend fun fetchAgentPlanUsage(agentId: String): PlanUsageResponse {
        val (origin, token) = live()
        return withContext(Dispatchers.IO) {
            api.agentPlanUsage(origin, token, agentId)
        }
    }

    suspend fun fetchCollabOverview(workspaceId: String): Triple<List<CollabSidebarItem>, List<CollabContactGroup>, List<CollabSpaceSummary>> {
        val (origin, token) = live()
        return withContext(Dispatchers.IO) {
            val items = api.collabSidebar(origin, token, workspaceId)
            val groups = api.collabContactGroups(origin, token, workspaceId)
            val spaces = api.collabSpaces(origin, token, workspaceId)
            Triple(items, groups, spaces)
        }
    }

    suspend fun fetchCollabChatState(
        spaceId: String,
        isGroup: Boolean,
        limit: Int = 80,
    ): Pair<CollabMessagesPage, List<CollabSpaceMember>> {
        val (origin, token) = live()
        return withContext(Dispatchers.IO) {
            val page = api.collabMessagesPage(origin, token, spaceId, limit = limit, latest = true)
            val members = if (isGroup) api.collabSpaceMembers(origin, token, spaceId) else emptyList()
            page to members
        }
    }

    suspend fun fetchCollabMessagesPage(
        spaceId: String,
        limit: Int = 80,
        sinceSeq: Long? = null,
        beforeSeq: Long? = null,
        latest: Boolean = sinceSeq == null && beforeSeq == null,
    ): CollabMessagesPage {
        val (origin, token) = live()
        return withContext(Dispatchers.IO) {
            api.collabMessagesPage(
                origin = origin,
                token = token,
                spaceId = spaceId,
                limit = limit,
                sinceSeq = sinceSeq,
                beforeSeq = beforeSeq,
                latest = latest,
            )
        }
    }

    suspend fun fetchCollabSpaceMembersOnly(spaceId: String): List<CollabSpaceMember> {
        val (origin, token) = live()
        return withContext(Dispatchers.IO) {
            api.collabSpaceMembers(origin, token, spaceId)
        }
    }

    suspend fun postCollabMessage(
        spaceId: String,
        content: String,
        to: List<String> = emptyList(),
        inReplyTo: String? = null,
        delaySeconds: Int? = null,
        operationId: String = java.util.UUID.randomUUID().toString().lowercase(),
    ) {
        val (origin, token) = live()
        withContext(Dispatchers.IO) {
            api.collabPostMessage(origin, token, spaceId, content, to, inReplyTo, delaySeconds, operationId)
        }
    }

    suspend fun reactCollab(spaceId: String, messageId: String, emoji: String) {
        val (origin, token) = live()
        withContext(Dispatchers.IO) {
            api.collabReact(origin, token, spaceId, messageId, emoji)
        }
    }

    suspend fun markCollabThreadRead(threadId: String, seq: Int? = null, read: Boolean = true) {
        val (origin, token) = live()
        withContext(Dispatchers.IO) {
            if (read) api.collabMarkRead(origin, token, threadId, seq)
            else api.collabMarkUnread(origin, token, threadId)
        }
    }

    suspend fun execCollabCommand(operation: String, input: Map<String, Any?>) {
        val (origin, token) = live()
        withContext(Dispatchers.IO) {
            api.collaboration(origin, token, operation, input)
        }
    }

    suspend fun createCollabAssistantFull(
        workspaceId: String,
        name: String,
        agentId: String?,
        roleId: String?,
        personaPrompt: String?,
        avatar: CollabBotAvatarConfig,
        isSupervisor: Boolean,
        targetSpaceId: String? = null,
    ) {
        val (origin, token) = live()
        withContext(Dispatchers.IO) {
            val convId = api.collabCreateMember(
                origin = origin,
                token = token,
                workspaceId = workspaceId,
                name = name,
                agentId = agentId,
                roleId = roleId,
                personaPrompt = personaPrompt,
                avatar = avatar,
                color = avatar.color,
                isSupervisor = isSupervisor,
            )
            if (!targetSpaceId.isNullOrBlank() && !convId.isNullOrBlank()) {
                api.collabAddMemberToSpace(origin, token, targetSpaceId, convId, name)
            }
        }
    }

    suspend fun addCollabMemberToSpace(spaceId: String, conversationId: String, nickname: String) {
        val (origin, token) = live()
        withContext(Dispatchers.IO) {
            api.collabAddMemberToSpace(origin, token, spaceId, conversationId, nickname)
        }
    }

    suspend fun resolveCollabMemberSession(memberId: String, threadId: String): String? {
        val (origin, token) = live()
        return withContext(Dispatchers.IO) {
            api.collabResolveSession(origin, token, memberId, threadId)
        }
    }

    suspend fun resolveCollabPendingCard(
        cardId: String,
        decision: String? = null,
        answer: String? = null,
        declined: Boolean = false,
    ) {
        val (origin, token) = live()
        withContext(Dispatchers.IO) {
            api.collabResolveCard(origin, token, cardId, decision, answer, declined)
        }
    }

    suspend fun cancelCollabSpaceTurn(spaceId: String, memberId: String) {
        val (origin, token) = live()
        withContext(Dispatchers.IO) {
            api.collabCancelSpaceTurn(origin, token, spaceId, memberId)
        }
    }

    suspend fun fetchCollabDetailData(
        workspaceId: String,
        spaceId: String,
        isGroup: Boolean,
        memberIdentityId: String?,
    ): CollabDetailBundle {
        val (origin, token) = live()
        return withContext(Dispatchers.IO) {
            val members = if (isGroup) api.collabSpaceMembers(origin, token, spaceId).filter { it.isAgent } else emptyList()
            val leadId = if (isGroup) {
                api.collabSpaces(origin, token, workspaceId).firstOrNull { it.spaceId == spaceId }?.leadMemberId.orEmpty()
            } else ""
            val memberCfg = if (!isGroup && !memberIdentityId.isNullOrBlank()) {
                api.collabMemberConfig(origin, token, memberIdentityId)
            } else null
            val memory = api.collabMemoryView(origin, token, spaceId, memberIdentityId)
            val collection = api.collabCollectionItems(origin, token, spaceId)
            CollabDetailBundle(
                members = members,
                leadMemberId = leadId,
                memberConfig = memberCfg,
                memory = memory,
                collection = collection,
            )
        }
    }

    suspend fun fetchRolesAndTeams(workspaceId: String): Pair<List<SubagentRoleItem>, List<CollabTeam>> {
        val (origin, token) = live()
        return withContext(Dispatchers.IO) {
            val roles = api.listSubagentRoles(origin, token, workspaceId)
            val teams = api.collabTeamsList(origin, token, workspaceId)
            roles to teams
        }
    }

    // ---- Engine handoff (conversation_preview/confirm_engine_handoff) ----
    private val _handoff = MutableStateFlow(HandoffUiState())
    val handoff: StateFlow<HandoffUiState> = _handoff

    fun openHandoff(conversationId: String) {
        _handoff.value = HandoffUiState(open = true, conversationId = conversationId, loadingInstances = true)
        viewModelScope.launch {
            runCatching {
                val (origin, token) = live()
                withContext(Dispatchers.IO) { api.providerInstances(origin, token) }
            }.onSuccess { list ->
                _handoff.update { it.copy(instances = list, loadingInstances = false) }
            }.onFailure { e ->
                // Instances are optional (default instance is used); engine choice still works.
                _handoff.update { it.copy(loadingInstances = false, instancesError = e.message ?: "无法读取账号实例") }
            }
        }
        if (_state.value.catalog == null) loadCatalogSilent()
    }

    fun closeHandoff() { _handoff.value = HandoffUiState() }

    fun selectHandoffTarget(engine: String, instanceId: String?) {
        _handoff.update { it.copy(targetEngine = engine, targetInstanceId = instanceId, preview = null, error = null, done = false) }
    }

    fun previewHandoff() {
        val h = _handoff.value
        if (h.targetEngine.isBlank() || h.busy) return
        _handoff.update { it.copy(busy = true, error = null, preview = null) }
        viewModelScope.launch {
            runCatching {
                val (origin, token) = live()
                withContext(Dispatchers.IO) {
                    api.previewEngineHandoff(origin, token, h.conversationId, h.targetEngine, h.targetInstanceId)
                }
            }.onSuccess { p -> _handoff.update { it.copy(busy = false, preview = p) } }
                .onFailure { e -> _handoff.update { it.copy(busy = false, error = e.message ?: "预览失败") } }
        }
    }

    fun confirmHandoff() {
        val h = _handoff.value
        if (h.targetEngine.isBlank() || h.busy || !_state.value.connection.allowsWrites) return
        _handoff.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            runCatching {
                val (origin, token) = live()
                withContext(Dispatchers.IO) {
                    api.confirmEngineHandoff(origin, token, h.conversationId, h.targetEngine, h.targetInstanceId)
                }
            }.onSuccess {
                _handoff.update { it.copy(busy = false, done = true) }
                loadCatalogSilent()
            }.onFailure { e -> _handoff.update { it.copy(busy = false, error = e.message ?: "切换失败") } }
        }
    }

    // ---- Side chat (conversation_side_chat_send/abort); one-shot request, no streaming over HTTP ----
    private val sideChatApi by lazy {
        HostApi(
            OkHttpTransport(
                okhttp3.OkHttpClient.Builder()
                    .socketFactory(dev.vibex.companion.app.net.TcpNoDelaySocketFactory)
                    .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
                    // Host side-chat timeout is 180s.
                    .readTimeout(200, java.util.concurrent.TimeUnit.SECONDS)
                    .build(),
            ),
        )
    }
    private val sideChatJobs = java.util.concurrent.ConcurrentHashMap<String, Job>()
    private val _sideChats = MutableStateFlow<Map<String, SideChatUiState>>(emptyMap())
    val sideChats: StateFlow<Map<String, SideChatUiState>> = _sideChats

    private fun updateSideChat(conversationId: String, f: (SideChatUiState) -> SideChatUiState) {
        _sideChats.update { it + (conversationId to f(it[conversationId] ?: SideChatUiState())) }
    }

    fun sendSideChat(conversationId: String, prompt: String, items: List<TimelineItem>) {
        val text = prompt.trim()
        val cur = _sideChats.value[conversationId] ?: SideChatUiState()
        if (text.isEmpty() || cur.sending) return
        val history = cur.messages
        val reqId = cur.sideChatId
        val userMsg = SideChatMessage(java.util.UUID.randomUUID().toString(), "user", text)
        updateSideChat(conversationId) { it.copy(messages = it.messages + userMsg, sending = true) }
        val context = buildSideChatContext(items)
        sideChatJobs[conversationId] = viewModelScope.launch {
            runCatching {
                val (origin, token) = live()
                withContext(Dispatchers.IO) {
                    sideChatApi.sideChatSend(origin, token, conversationId, reqId, text, context, history)
                }
            }.onSuccess { r ->
                updateSideChat(conversationId) {
                    it.copy(
                        sending = false,
                        messages = it.messages + SideChatMessage(java.util.UUID.randomUUID().toString(), "assistant", r.content, r.toolCalls),
                    )
                }
            }.onFailure { e ->
                if (e is kotlinx.coroutines.CancellationException) return@onFailure
                if (e is AuthRequiredException) { fail(e); updateSideChat(conversationId) { it.copy(sending = false) }; return@onFailure }
                val raw = e.message.orEmpty()
                val msg = when {
                    raw.contains("cancelled", true) -> "已中止"
                    raw.contains("timeout", true) || raw.contains("timed out", true) -> "旁路对话超时，Host 未在限定时间内返回"
                    raw.contains("not currently connected to the relay", true) -> "电脑当前离线或未连接到 Dimo 云中继"
                    raw.isBlank() -> "旁路对话失败"
                    else -> raw.replace(Regex("vibex", RegexOption.IGNORE_CASE), "Dimo")
                }
                updateSideChat(conversationId) {
                    it.copy(sending = false, messages = it.messages + SideChatMessage(java.util.UUID.randomUUID().toString(), "assistant", msg, isError = true))
                }
            }
        }
    }

    fun abortSideChat(conversationId: String) {
        val cur = _sideChats.value[conversationId] ?: return
        if (!cur.sending) return
        sideChatJobs.remove(conversationId)?.cancel()
        updateSideChat(conversationId) {
            it.copy(sending = false, messages = it.messages + SideChatMessage(java.util.UUID.randomUUID().toString(), "assistant", "已中止", isError = true))
        }
        // Tell the Host to stop the in-flight run; best-effort, failure surfaced.
        viewModelScope.launch {
            runCatching {
                val (origin, token) = live()
                withContext(Dispatchers.IO) { api.sideChatAbort(origin, token, conversationId, cur.sideChatId) }
            }.onFailure { fail(it) }
        }
    }

    fun clearSideChat(conversationId: String) {
        sideChatJobs.remove(conversationId)?.cancel()
        _sideChats.update { it - conversationId }
    }

    internal fun fail(error: Throwable) {
        if (error is AuthRequiredException) {
            handleForcedOfflineByRevocation()
            return
        }
        val raw = error.message.orEmpty()
        val message = when {
            raw.contains("is not registered") -> "电脑端需要更新后重启"
            raw.contains("timeout", true) || raw.contains("timed out", true) -> "连接超时"
            raw.contains("not currently connected to the relay", true) ||
                raw.contains("Host is offline", true) ||
                raw.contains("Bad Gateway", true) ||
                raw.contains("502") -> "电脑当前离线或未连接到 Dimo 云中继"
            raw.contains("Host health check", true) ||
                raw.contains("/t/") -> "电脑端暂未响应，请确认电脑在线"
            raw.isBlank() -> "请求失败"
            else -> raw.replace(Regex("vibex", RegexOption.IGNORE_CASE), "Dimo")
        }
        _state.update { it.copy(error = message, pairing = false) }
        scheduleAutoDismissNotice(3_500L)
    }
}

data class HandoffUiState(
    val open: Boolean = false,
    val conversationId: String = "",
    val instances: List<ProviderInstanceItem> = emptyList(),
    val loadingInstances: Boolean = false,
    val instancesError: String? = null,
    val targetEngine: String = "",
    val targetInstanceId: String? = null,
    val preview: EngineHandoffPreview? = null,
    val busy: Boolean = false,
    val error: String? = null,
    val done: Boolean = false,
)

data class SideChatUiState(
    val sideChatId: String = java.util.UUID.randomUUID().toString(),
    val messages: List<SideChatMessage> = emptyList(),
    val sending: Boolean = false,
)
