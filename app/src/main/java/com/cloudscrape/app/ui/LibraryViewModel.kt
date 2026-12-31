package com.cloudscrape.app.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import android.provider.DocumentsContract
import com.cloudscrape.app.BuildConfig
import com.cloudscrape.app.R
import kotlinx.coroutines.sync.withLock
import androidx.lifecycle.*
import com.cloudscrape.app.data.*
import com.cloudscrape.app.domain.*
import com.cloudscrape.app.work.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.util.UUID

internal enum class LoginPhase { CHOICE, REQUESTING, WAITING, CONFIRMING, MOUNTING }
internal class AliBinding(
    val phase: LoginPhase=LoginPhase.CHOICE, val type: String="resource", val link: String="",
    val launch: Boolean=false, val error: String?=null
) {
    fun copy(phase: LoginPhase=this.phase,launch: Boolean=this.launch) = AliBinding(phase,type,link,launch,error)
}

private val root = CloudFile("root","","/",true)
data class State(
    val taskKind: TaskKind?=null, val stopping: Boolean=false,
    val find: DriveFind? = null, val receipt: String? = null,
    val sort: SortOption = SortOption(),
    val directoryGeneration: Long = 0, val refreshing: Boolean = false,
    val loaded: Boolean=true, val folders: List<FolderPlan> = emptyList(), val folderChecks:Set<String> = emptySet(),
    val sync:SyncStatus=SyncStatus.IDLE, val syncError:String?=null, val offer:RestoreOffer?=null, val notice:Int?=null,
    val profile: Profile? = null, val account: String = "", val accounts: List<Account> = emptyList(),
    val rules: Rules = Rules(), val keys: Keys = Keys(), val crumbs: List<CloudFile> = listOf(root),
    val favorites: List<FavoriteEntity> = emptyList(), val files: List<CloudFile> = emptyList(),
    val picked: Set<String> = emptySet(), val plans: List<Plan> = emptyList(), val checked: Set<String> = emptySet(),
    val origin: List<CloudFile> = listOf(root), val busy: Boolean = false, val progress: Progress? = null,
    val error: String? = null, val batch: BatchEntity? = null, val changes: List<ChangeEntity> = emptyList()
) {
    val chosenFiles get() = if (rules.renameFiles) plans.filter { it.ready && it.id in checked } else emptyList()
    val chosenFolders get() = if (rules.renameFolders) folders.filter { it.ready && it.file.id in folderChecks } else emptyList()
    val here get() = crumbs.last()
    val folderSource get() = accounts.any { it.key == account && it.isFolder }
    val webDavSource get() = accounts.any { it.key == account && it.isWebDav }
    val canManualRename get() = !folderSource
    val canTrash get() = !folderSource && !webDavSource
    val localFolder get() = accounts.firstOrNull { it.key == account }?.treeUri?.let {
        it.startsWith("content://com.android.externalstorage.documents/") ||
            it.startsWith("content://com.android.providers.downloads.documents/")
    } == true
}
class LibraryViewModel(app: Application) : AndroidViewModel(app) {
    private val vault by lazy { Vault.shared(app) }
    private val database by lazy { LibraryDatabase.open(app) }
    private val dao by lazy { database.dao() }
    private val resolver = app.contentResolver
    private val mutable = MutableStateFlow(State(loaded=false))
    val ui = mutable.asStateFlow()
    val accountState: StateFlow<AccountState> = ui.map {
        if (!it.loaded) AccountState.Loading else AccountState.from(it.accounts,it.account)
    }.stateIn(viewModelScope,SharingStarted.Eagerly,AccountState.Loading)
    private val s get() = mutable.value
    private fun set(block: State.() -> State) { mutable.update(block) }
    private val directories = DirectoryMemory()
    private val sortPreferences = SortPreferences(app)

    fun changeSort(next: SortOption) {
        if (s.profile == null || s.busy || next == s.sort) return
        job {
            val reordered = s.files.orderedBy(next)
            try {
                sortPreferences.save(next)
            } catch (_: java.io.IOException) {
                error(getApplication<Application>().getString(R.string.sort_save_failed))
            }
            directories.reordered(s.here.id, reordered, next)
            // Publish the files and new viewport generation in one update. An old
            // onDispose cannot save its scroll offset over the new zero position.
            set { copy(sort = next, files = reordered, directoryGeneration = directories.generation) }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val history = ui.map { it.profile?.drive }.distinctUntilChanged().flatMapLatest { drive ->
        if (drive == null) flowOf(emptyList()) else database.summaries().historyFor(drive)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000, 0), emptyList())

    internal fun position(id: String, grid: Boolean) = directories.position(id, grid)
    internal fun rememberPosition(id: String, grid: Boolean, generation: Long, position: ScrollPosition) {
        if (s.here.id == id) directories.save(id, grid, generation, position)
    }

    fun refreshFolder() = job {
        directories.refresh(s.here.id)
        set { copy(directoryGeneration = directories.generation, refreshing = true) }
        try { load(s.crumbs) } finally { set { copy(refreshing = false) } }
    }

    private lateinit var provider: CloudStorageProvider
    private lateinit var catalog: Catalog
    private var catalogKey: Pair<String, String>? = null
    private fun ensureCatalog(tmdb: String, lang: String): Catalog {
        val nextKey = tmdb to lang
        if (catalogKey != nextKey || !::catalog.isInitialized) {
            catalog = TmdbCatalog(tmdb, lang)
            catalogKey = nextKey
        }
        return catalog
    }
    private val binding = MutableStateFlow<AliBinding?>(null)
    internal val aliBinding = binding.asStateFlow()
    private var loginJob: Job? = null
    private var waitingLogin: OpenListLogin? = null
    internal fun returnedFromAli() { waitingLogin?.clientReturned() }

    private suspend fun resumeAliLogin() {
        val raw = withContext(Dispatchers.IO) { vault.read(PendingAliLogin.KEY) }
        if (raw.isBlank()) return
        val pending = runCatching { codec.decodeFromString<PendingAliLogin>(raw) }.getOrNull()
        val prior = s.accounts.find { it.key == pending?.priorKey }
        if (pending == null || !pending.valid() || (pending.priorKey != null && prior == null)) {
            withContext(Dispatchers.IO) { vault.put(PendingAliLogin.KEY, "") }
            return
        }
        replacing = prior
        beginAli(pending.drive,pending.label,resume=pending)
    }


    private var replacing: Account?=null
    internal val reauthorizing get()=replacing!=null
    internal fun showAli(prior:Account?=null, error:String?=null) {
        if (!s.busy) {
            replacing=prior
            binding.value=AliBinding(type=prior?.driveType ?: "resource", error=error)
        }
    }
    internal fun restartAli() { dismissAli(); showAli(replacing) }
    private suspend fun retirePrevious(prior:Account?, next:Account) {
        if (prior==null || prior.key==next.key || prior.isFolder) return
        vault.remove(prior.key)
        set { copy(accounts=vault.accounts()) }
    }
    internal fun dismissAli() {
        if (binding.value?.phase==LoginPhase.MOUNTING) return
        loginJob?.cancel()
        waitingLogin=null
        vault.put(PendingAliLogin.KEY,"")
        binding.value=null
    }
    internal fun openedAli() {
        binding.update { it?.copy(launch=false) }
    }
    internal fun beginAli(type: String, label: String, manual: String?=null, resume: PendingAliLogin?=null) {
        if (s.busy || (binding.value != null && binding.value?.phase != LoginPhase.CHOICE)) return
        loginJob?.cancel()
        binding.value=AliBinding(LoginPhase.REQUESTING,type)
        loginJob=viewModelScope.launch {
            try {
                val grant=if (manual==null) {
                    val login=OpenListLogin()
                    val code = if (resume == null) login.start() else login.resume(resume)
                    ensureActive()
                    val pending = resume ?: PendingAliLogin(code.id,type,label,replacing?.key)
                    vault.put(PendingAliLogin.KEY,codec.encodeToString(pending))
                    waitingLogin = login
                    binding.value=AliBinding(LoginPhase.WAITING,type,code.appLink,launch=resume==null)
                    login.awaitGrant(code, pending.started) { binding.update { it?.copy(phase=LoginPhase.CONFIRMING) } }
                } else {
                    require(manual.length in 24..8192 && manual.none { it.isWhitespace() }) {
                        "请填写 OpenList 授权页生成的刷新令牌 · Use an OpenList refresh token"
                    }
                    AliGrant(manual)
                }
                ensureActive()
                waitingLogin=null
                vault.put(PendingAliLogin.KEY,"")
                binding.value=AliBinding(LoginPhase.MOUNTING,type)
                set { copy(busy=true,error=null) }
                try {
                    val account = Account(
                        key = "ol-" + UUID.randomUUID(),
                        client = AliyunDriveClient.OPENLIST_RELAY,
                        secret = "",
                        refresh = grant.refresh,
                        access = grant.access,
                        until = jwtExpiryMillis(grant.access),
                        nickname = grant.nickname.ifBlank { label },
                        avatar = grant.avatar,
                        driveType = type,
                    )
                    try {
                        connect(account)
                        retirePrevious(replacing,account)
                        replacing=null
                        binding.value=null
                    } catch (e: Exception) {
                        if (s.account!=account.key) throw e
                        binding.value=null
                        set { copy(error=e.reason()) }
                    }
                } finally {
                    set { copy(busy=false,accounts=vault.accounts()) }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                ensureActive()
                waitingLogin=null
                runCatching { vault.put(PendingAliLogin.KEY,"") }
                val reason=when(e) {
                    is ExpiredGrant, is BridgeError -> e.reason()
                    is java.io.IOException -> "网络或本机连接中断，请重试 · Check your connection"
                    else -> "未能连接，请核对授权和所选盘 · Check authorization and drive"
                }
                binding.value=AliBinding(LoginPhase.CHOICE,type,error=reason)
            }
        }
    }

    private var syncJob: Job?=null
    private val syncMutex=kotlinx.coroutines.sync.Mutex()
    private var pendingRestore: Pair<HistoryFile,Boolean>?=null
    private fun repository()=HistoryRepository(database,requireNotNull(s.profile).drive)
    private fun expired(key:String) {
        val account=vault.accounts().firstOrNull { it.key==key && !it.isFolder } ?: return
        vault.save(account.copy(expired=true))
        set { copy(accounts=vault.accounts()) }
    }
    fun clearNotice()=set { copy(notice=null) }
    private fun notifyUser(id:Int)=set { copy(notice=id) }

    // No upload until the existing cloud revision has been checked. Failed dirty
    // revisions survive a process restart and are retried on the next connection.
    private fun synchronize(debounce:Boolean=false,forceRestore:Boolean=false,attempt:Int=0) {
        val cloud=provider as? CloudDrive ?: return
        val repo=repository()
        val key=s.account
        val previousSync=syncJob
        // Let an in-flight promotion finish. Only coalesce timers and probes.
        if (s.sync!=SyncStatus.SYNCING) previousSync?.cancel()
        syncJob=viewModelScope.launch {
            if (debounce) delay(1400L)
            if (attempt>0) delay(5000L shl (attempt-1))
            ui.first { !it.busy }
            if (s.account!=key || provider!==cloud) return@launch
            try {
                syncMutex.withLock {
                    if (pendingRestore!=null) return@launch
                    set { copy(sync=SyncStatus.CHECKING,syncError=null) }
                    val remote=CloudJournal(cloud)
                    val saved=repo.state()
                    val found=withContext(Dispatchers.IO) { remote.discover() }
                    if (found!=null && (forceRestore || found.revision!=saved.revision)) {
                        if (s.account!=key) return@launch
                        pendingRestore=found to true
                        set { copy(sync=SyncStatus.AVAILABLE,offer=RestoreOffer(found.batches.size,true,found.drive!=repo.drive)) }
                        return@launch
                    }
                    if (forceRestore && found==null) notifyUser(R.string.no_backup)
                    if (saved.pending || found==null && repo.hasHistory()) {
                        if (!saved.pending) repo.mark()
                        val generation=repo.state().generation
                        set { copy(sync=SyncStatus.SYNCING) }
                        val file=repo.snapshot()
                        withContext(Dispatchers.IO) { remote.publish(file,saved.revision) }
                        repo.published(file.revision,generation)
                        val pending=repo.state().pending
                        set { copy(sync=if (pending) SyncStatus.PENDING else SyncStatus.SYNCED) }
                    } else set { copy(sync=if (found==null) SyncStatus.IDLE else SyncStatus.SYNCED) }
                }
            } catch (e:CancellationException) { throw e }
            catch (e:Exception) {
                if (s.account!=key || provider!==cloud) return@launch
                if (e is ExpiredGrant) expired(key)
                set { copy(sync=SyncStatus.FAILED,syncError=e.reason()) }
                if (syncJob==coroutineContext[Job] && attempt<3 && e !is ExpiredGrant && repo.state().pending)
                    synchronize(attempt=attempt+1)
            }
        }
    }
    fun checkBackup() { if (!s.busy && s.profile!=null) synchronize(forceRestore=true) }
    fun retryBackup() { if (!s.busy && s.profile!=null) synchronize() }
    private suspend fun changed() {
        if (provider is CloudDrive) {
            repository().mark()
            if (s.sync!=SyncStatus.SYNCING) set { copy(sync=SyncStatus.PENDING) }
            synchronize(debounce=true)
        }
    }
    fun declineRestore() {
        pendingRestore=null
        set { copy(offer=null) }
    }
    fun acceptRestore() = job {
        val (file,fromCloud)=pendingRestore ?: return@job
        val repo=repository()
        val count=try { syncMutex.withLock { withContext(Dispatchers.IO) { repo.merge(file,fromCloud) } } }
        finally {
            pendingRestore=null
            set { copy(offer=null) }
        }
        set { copy(offer=null,batch=null,changes=emptyList(),sync=SyncStatus.IDLE) }
        notifyUser(if (count>0) R.string.restored else R.string.no_new)
        synchronize(debounce=true)
    }
    fun deleteHistory(batch:BatchEntity)=job {
        repository().delete(batch)
        set { copy(batch=null,changes=emptyList()) }
        notifyUser(R.string.history_removed)
        if (provider is CloudDrive) synchronize(debounce=true)
    }
    fun exportHistory(uri:Uri,drive:String)=job {
        check(drive==s.profile?.drive && uri.scheme=="content")
        val repo=repository()
        withContext(Dispatchers.IO) {
            val data=repo.snapshot().encode()
            checkNotNull(resolver.openOutputStream(uri,"wt")).use { it.write(data) }
        }
        notifyUser(R.string.export_ok)
    }
    fun importHistory(uri:Uri,drive:String)=job {
        check(drive==s.profile?.drive && uri.scheme=="content")
        val data=withContext(Dispatchers.IO) {
            checkNotNull(resolver.openInputStream(uri)).use { stream ->
                val output=java.io.ByteArrayOutputStream()
                val buffer=ByteArray(32768)
                while (true) {
                    val n=stream.read(buffer)
                    if (n<0) break
                    require(output.size()+n<=MAX_HISTORY_BYTES) { "超过 8 MiB · File too large" }
                    output.write(buffer,0,n)
                }
                HistoryFile.parse(output.toByteArray())
            }
        }
        pendingRestore=data to false
        set { copy(offer=RestoreOffer(data.batches.size,false,data.drive!=drive)) }
    }

    fun operations(files:Boolean,folders:Boolean)=job {
        val next=s.rules.copy(renameFiles=files,renameFolders=folders)
        dao.save(RuleEntity(json=codec.encodeToString(next)))
        set { rebuild(plans,next) }
    }
    fun toggleFolder(id:String) {
        if (!s.busy && s.rules.renameFolders && s.folders.any { it.file.id==id && it.ready }) set { copy(folderChecks=if (id in folderChecks) folderChecks-id else folderChecks+id) }
    }
    fun editFolder(item:FolderPlan,name:String) {
        if (s.busy || !SafeName.valid(name) || name==item.file.name) return
        set { copy(folders=folders.map { if (it.file.id==item.file.id) it.copy(target=name,custom=true) else it },
            folderChecks=folderChecks+item.file.id) }
    }
    private fun location()=s.crumbs.joinToString("/") { it.name.trim('/') }.ifBlank { "/" }
    private suspend fun reconcile(batch:BatchEntity) {
        directories.invalidateListings()
        val rows=dao.entries(batch.id)
        if (rows.any { it.error.contains("Reauthorize AliPan") }) expired(s.account)
        val store=database.history()
        val names=mutableMapOf<String,String>()
        for (row in rows.filter { it.folder && it.status in listOf("DONE","UNDONE") }) {
            val name=if (row.status=="DONE") row.newName else row.oldName
            store.renameStar(batch.drive,row.fileId,name)
            names[row.fileId]=name
        }
        if (names.isNotEmpty()) {
            store.invalidate(batch.drive)
            val favorites=dao.favorites(batch.drive)
            set { copy(favorites=favorites,crumbs=crumbs.map { f -> names[f.id]?.let { f.copy(name=it) } ?: f }) }
        }
        changed()
    }
    private var findJob: Job? = null

    fun startFind() {
        if (!s.busy && s.profile != null) {
            findJob?.cancel()
            set { copy(find=DriveFind(crumbs)) }
        }
    }
    fun closeFind() {
        findJob?.cancel()
        set { copy(find=null) }
    }
    fun runFind(text: String, hereOnly: Boolean, immediate: Boolean = false) {
        val old = s.find ?: return
        if (old.entered != null || s.busy) return
        findJob?.cancel()
        val current = DriveFind(old.home,text,hereOnly,loading=text.isNotBlank())
        set { copy(find=current) }
        if (text.isBlank()) return
        val repo = DriveSearchRepository(provider)
        val key = s.account
        val order = s.sort
        findJob = viewModelScope.launch {
            try {
                if (!immediate) delay(400)
                val hits = mutableListOf<SearchHit>()
                val comparator = DriveItemComparator(order)
                repo.find(text,current.home,hereOnly).collect { page ->
                    val rows = withContext(Dispatchers.Default) {
                        hits.addAll(page)
                        hits.sortWith { a,b -> comparator.compare(a.file,b.file) }
                        hits.toList()
                    }
                    ensureActive()
                    if (s.account == key) set { copy(find=find?.copy(hits=rows)) }
                }
                ensureActive()
                set { copy(find=find?.copy(loading=false)) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                ensureActive()
                if (s.account != key) return@launch
                if (e is ExpiredGrant) expired(key)
                set { copy(find=find?.copy(loading=false,error=e.reason())) }
            }
        }
    }

    private suspend fun pauseFind() {
        findJob?.cancelAndJoin()
        set { copy(find=find?.let { it.copy(loading=false,paused=it.loading || it.paused) }) }
    }

    fun pickHit(id: String) {
        if (!s.busy) set {
            val q = find ?: return@set this
            copy(find=q.copy(picked=if (id in q.picked) q.picked-id else q.picked+id))
        }
    }

    fun openHit(hit: SearchHit, first: Int, offset: Int) = job {
        val q = s.find ?: return@job
        check(hit.file.folder && hit in q.hits)
        pauseFind()
        load(hit.parents+hit.file)
        set { copy(find=q.copy(first=first,offset=offset,entered=hit.file.id,loading=false,paused=q.loading || q.paused)) }
    }

    fun returnToFind() = job {
        val q = s.find ?: return@job
        val cached = directories.listing(q.home.last().id,s.sort)
        if (cached != null) set { copy(crumbs=q.home,files=cached,picked=emptySet()) }
        else load(q.home)
        set { copy(find=q.copy(entered=null)) }
    }

    private fun sourcePath(file: CloudFile): String {
        if (s.files.any { it==file }) return location()
        return requireNotNull(s.find?.takeIf { it.entered == null }?.hits?.firstOrNull { it.file==file }).path
    }

    private fun updateHits(file: CloudFile, updated: CloudFile?) {
        val query = s.find ?: return
        val hits = query.hits.mapNotNull { hit ->
            when {
                hit.file.id == file.id -> updated?.takeIf { it.name.contains(query.query.trim(),true) }?.let { hit.copy(file=it) }
                hit.parents.any { it.id == file.id } -> updated?.let { replacement ->
                    hit.copy(parents=hit.parents.map { if (it.id == file.id) replacement else it })
                }
                else -> hit
            }
        }
        val order = DriveItemComparator(s.sort)
        val ids = hits.map { it.file.id }.toSet()
        val home = query.home.map { if (it.id==file.id && updated!=null) updated else it }
        set { copy(find=query.copy(home=home,hits=hits.sortedWith { a,b -> order.compare(a.file,b.file) },
            picked=query.picked.intersect(ids),loading=false)) }
    }

    fun rename(file:CloudFile,name:String)=job {
        require(!s.folderSource)
        pauseFind()
        val location=sourcePath(file)
        val manualRunner = runner()
        val batch=manualRunner.manual(file,name,location)
        reconcile(batch)
        val row=dao.entries(batch.id).single()
        if (row.status!="DONE") error(row.error)
        val verified = manualRunner.verifiedRename(file, name)
        val updated = file.copy(name = name, updatedAt = verified?.updatedAt ?: file.updatedAt,
            createdAt = verified?.createdAt ?: file.createdAt)
        val renamed = s.files.map { if (it.id==file.id) updated else it }.orderedBy(s.sort)
        set { clearPreview().copy(files=renamed) }
        directories.completed(s.here.id, s.files, s.sort)
        updateHits(file,updated)
        notifyUser(R.string.rename_ok)
    }
    fun trash(file:CloudFile)=job {
        val drive=requireNotNull(s.profile).drive
        val cloud=provider as CloudDrive
        pauseFind()
        sourcePath(file)
        check(file.id!="root" && s.crumbs.none { it.id==file.id } && cloud.get(file.id).sameSourceAs(file)) {
            "文件已变化，请刷新 · Source changed"
        }
        cloud.trash(file.id)
        directories.invalidateListings()
        database.history().apply {
            unstar(drive,file.id)
            if (drive.startsWith("ol-")) purgeStars(drive)
            invalidate(drive)
        }
        val fav=dao.favorites(drive)
        set { clearPreview().copy(files=files.filterNot { it.id==file.id },favorites=fav,picked=picked-file.id) }
        updateHits(file,null)
        notifyUser(R.string.trash_ok)
        val latest=attempt { cloud.orderedListings(s.here.id, s.sort, atomic=true).single() }.onFailure { if (it is ExpiredGrant) expired(s.account) }.getOrNull()
        if (latest!=null && latest.none { it.id==file.id }) set { copy(files=latest) }
        directories.completed(s.here.id,s.files,s.sort)
    }


    private fun job(block: suspend () -> Unit) {
        if (s.busy) return
        connectionFailure=false
        set { copy(busy=true,error=null) }
        viewModelScope.launch {
            try { block() } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (e is ExpiredGrant && !connectionFailure) withContext(Dispatchers.IO) { expired(s.account) }
                set { copy(error=e.reason()) }
            }
            finally {
                val latest = withContext(NonCancellable + Dispatchers.IO) {
                    runCatching { vault.accounts() }.getOrElse { s.accounts }
                }
                set { copy(busy=false,progress=null,accounts=latest) }
            }
        }
    }
    init {
        job {
            val (r, accounts, keys, savedSort, activeKey) = withContext(Dispatchers.IO) {
                runCatching { LegacyOpenListMigrator.migrateIfNeeded(getApplication(), vault) }
                val rules = runCatching { dao.rules()?.let { codec.decodeFromString<Rules>(it.json) } }.getOrNull() ?: Rules()
                val ks = runCatching { vault.keys() }.getOrDefault(Keys())
                val accs = runCatching { vault.accounts() }.getOrDefault(emptyList())
                val sort = runCatching { sortPreferences.read() }.getOrDefault(SortOption())
                val currentKey = runCatching { vault.read("active") }.getOrDefault("")
                StartupSnapshot(rules, accs, ks, sort, currentKey)
            }
            set { copy(loaded=true,rules=r,keys=keys,accounts=accounts,sort=savedSort) }
            val active = accounts.firstOrNull { it.key == activeKey } ?: accounts.firstOrNull()
            val task = withContext(Dispatchers.IO) { queue.pending() }
            if (active != null && task != null) {
                val spec=withContext(Dispatchers.IO) { task.request() }
                val result=observe(task,spec)
                val latest=withContext(Dispatchers.IO) { vault.accounts() }.firstOrNull { it.key==active.key } ?: active
                connect(latest)
                if (spec.account==s.account && spec.drive==s.profile?.drive) {
                    receive(task,spec,result,false)
                    openTaskPage(if (spec.kind==TaskKind.SCAN) 1 else 2)
                } else withContext(Dispatchers.IO) { task.discard() }
            } else if (active != null) connect(active)
        }
        viewModelScope.launch {
            ui.first { !it.busy }
            if (binding.value == null) resumeAliLogin()
        }
    }

    private data class StartupSnapshot(
        val rules: Rules,
        val accounts: List<Account>,
        val keys: Keys,
        val sort: SortOption,
        val activeKey: String,
    )
    fun dismissError() = set { copy(error=null) }
    fun pick(id: String) = set { copy(picked=if (id in picked) picked-id else picked+id) }
    fun pickAll() = set { copy(picked=if (picked.isEmpty()) files.filter { it.video || it.folder }.map { it.id }.toSet() else emptySet()) }
    fun checkPlan(id: String) {
        if (!s.busy && s.rules.renameFiles && s.plans.any { it.id==id && it.ready })
            set { copy(checked=if (id in checked) checked-id else checked+id) }
    }
    internal fun choose(choices: PreviewChoices,invert: Boolean) {
        if (!s.busy) set { choices.apply(this,invert) }
    }
    fun switch(a: Account) = job { connect(a) }
    fun createFolder(name: String) = job {
        val clean = name.trim()
        require(SafeName.valid(clean)) { "名称为空或包含非法字符 · Invalid folder name" }
        require(s.files.none { it.name.equals(clean, true) }) { "目录已存在 · Folder already exists" }
        provider.createFolder(s.here.id, clean)
        directories.refresh(s.here.id)
        load(s.crumbs)
        notifyUser(R.string.folder_created)
    }

    fun pickVideosOnly() = set {
        val vids = files.filter { it.video }.map { it.id }.toSet()
        copy(picked = if (picked == vids && vids.isNotEmpty()) emptySet() else vids)
    }

    fun addWebDav(name: String, url: String, username: String, password: String) = job {
        val cleanUrl = url.trim().trimEnd('/')
        val parsed = cleanUrl.toHttpUrl()
        require(parsed.isHttps) { "WebDAV 仅支持 HTTPS 地址 · HTTPS URL required" }
        val label = name.trim().ifBlank { parsed.host }
        val key = "dav-" + UUID.randomUUID()
        val account = Account(key, cleanUrl, username.trim(), refresh = password, nickname = label, driveType = "webdav")
        connect(account)
    }

    fun refreshAccount(a:Account)=job {
        val active=s.account==a.key && s.profile!=null
        try {
            val source=if (active) provider else when {
                a.isWebDav -> WebDavDrive(a,database.documents(),{ s.rules.interval })
                else -> AliyunDriveClient(a,{ vault.save(it) },{ s.rules.interval })
            }
            val info=source.profile()
            val old=vault.accounts().first { it.key==a.key }
            vault.save(old.copy(nickname=info.name,avatar=info.avatar,used=info.used,total=info.total,
                expired=false,remoteId=info.drive))
            if (active) set { copy(profile=info) }
            notifyUser(R.string.account_linked)
        } catch (e:ExpiredGrant) {
            connectionFailure=true
            expired(a.key)
            throw e
        }
    }
    fun remove(a: Account) = job {
        if (a.key==s.account) {
            findJob?.cancelAndJoin()
            syncJob?.cancelAndJoin()
            syncMutex.withLock { Unit }
            pendingRestore=null
        }
        if (a.isFolder) {
            val tree = a.treeUri.toUri()
            if (resolver.persistedUriPermissions.any { it.uri == tree }) {
                resolver.releasePersistableUriPermission(tree, GRANTS)
            }
        }
        vault.remove(a.key)
        if (a.key == s.account) {
            directories.activate("", "")
            vault.put("active","")
            set { State(accounts=vault.accounts(),rules=rules,keys=keys,busy=true,sort=sort) }
            vault.accounts().firstOrNull()?.let { connect(it) }
        }
    }

    private companion object {
        const val GRANTS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }

    fun addFolder(uri: Uri, flags: Int) {
        viewModelScope.launch {
            ui.first { !it.busy }
            job {
                require(uri.scheme == "content" && DocumentsContract.isTreeUri(uri) && flags and GRANTS == GRANTS) {
                    "需要文件夹读写权限 · Select a writable folder"
                }
                val retained = resolver.persistedUriPermissions.any { it.uri == uri }
                resolver.takePersistableUriPermission(uri,GRANTS)
                val key = "tree-" + UUID.nameUUIDFromBytes(uri.toString().toByteArray())
                try {
                    connect(Account(key,"","",driveType="folder",treeUri=uri.toString()))
                } catch (t: Throwable) {
                    if (!retained && vault.accounts().none { it.key == key }) {
                        runCatching { resolver.releasePersistableUriPermission(uri,GRANTS) }
                    }
                    throw t
                }
            }
        }
    }

    fun startOAuth(prior:Account?=null): String {
        vault.put("oauth.prior",prior?.key.orEmpty())
        val session = MobileAuthorization.start(BuildConfig.ALI_CLIENT_ID)
        vault.put(MobileAuthorization.SESSION,codec.encodeToString(session))
        return session.requestUrl()
    }
    fun cancelOAuth() = vault.put(MobileAuthorization.SESSION,"")
    fun callback(url: String) {
        if (BuildConfig.ALI_CLIENT_ID.isBlank()) return
        val saved = vault.read(MobileAuthorization.SESSION)
        if (saved.isEmpty()) return
        val session = codec.decodeFromString<MobileAuthorization>(saved)
        val code = session.code(url,BuildConfig.ALI_CLIENT_ID)
        if (code == null) {
            set { copy(error="授权取消、已过期或回调不匹配 · Authorization was not completed") }
            return
        }
        cancelOAuth()
        viewModelScope.launch {
            ui.first { !it.busy }
            job {
                val prior=vault.accounts().firstOrNull { it.key==vault.read("oauth.prior") }
                val account=Account(UUID.randomUUID().toString(),session.client,"",driveType=prior?.driveType ?: "default")
                connect(account,code,session.verifier)
                retirePrevious(prior,account)
                vault.put("oauth.prior","")
            }
        }
    }

    // A failed or cancelled sign-in must not replace a working source.
    private suspend fun connect(a: Account, code: String = "", verifier: String = "") {
        findJob?.cancelAndJoin()
        try { attach(a,code,verifier) }
        catch (e: Exception) {
            connectionFailure=true
            if (e is ExpiredGrant) expired(a.key)
            throw e
        }
    }
    private var connectionFailure=false
    private suspend fun attach(a:Account,code:String,verifier:String) {
        var validated = code.isEmpty()
        var pending = a
        val next: CloudStorageProvider = when {
            a.isWebDav -> WebDavDrive(a,database.documents(),{ s.rules.interval })
            a.isFolder -> DocumentTreeDrive(resolver,a,database.documents()) { s.rules.interval }
            else -> {
                val client = AliyunDriveClient(a,{ updated ->
                    pending = updated
                    if (validated) vault.save(updated)
                },{ s.rules.interval })
                if (code.isNotEmpty()) client.authorize(code,MobileAuthorization.REDIRECT,verifier)
                client
            }
        }
        val info = next.profile()
        if (a.key.startsWith("ol-") && info.drive != a.key) {
            withContext(Dispatchers.IO) { database.history().migrateLegacyDrive(a.key, info.drive) }
        }
        val fav = dao.favorites(info.drive)
        var connected = false
        next.orderedListings(root.id, s.sort, atomic=false).collect { items ->
            if (!connected) {
                syncJob?.cancelAndJoin()
                syncMutex.withLock { Unit }
                pendingRestore=null
                validated = true
                pending=pending.copy(nickname=info.name,avatar=info.avatar,used=info.used,total=info.total,expired=false,remoteId=info.drive)
                vault.save(pending)
                vault.put("active",a.key)
                provider = next
                ensureCatalog(s.keys.tmdb, s.rules.language)
                directories.activate(a.key, info.drive)
                set { State(sort=sort,directoryGeneration=directories.generation,account=a.key,accounts=vault.accounts(),rules=rules,keys=keys,busy=true,
                    profile=info,favorites=fav,files=items) }
                connected = true
                synchronize()
            } else set { copy(files=items) }
        }
        directories.completed(root.id,s.files,s.sort)
    }

    private suspend fun load(path: List<CloudFile>) {
        val actual=if (path.last().id!="root" && path.last().parent.isBlank()) {
            path.dropLast(1)+provider.get(path.last().id)
        } else path
        val id = actual.last().id
        val sameFolder = id == s.here.id
        // Never replace a deep viewport with only page one during a write/reload.
        val atomic = sameFolder || directories.position(id, false) != null ||
            directories.position(id, true) != null
        provider.orderedListings(id, s.sort, atomic).collect { items ->
            set { copy(crumbs=actual,picked=emptySet(),files=items) }
        }
        directories.completed(id, s.files, s.sort)
    }

    fun browse(path: List<CloudFile>) = job {
        val search = s.find
        if (search?.entered!=null && path.none { it.id==search.entered }) closeFind()
        val id = path.last().id
        val parent = path.size < s.crumbs.size && s.crumbs[path.lastIndex].id == id
        val cached = if (parent) directories.listing(id, s.sort) else null
        if (cached != null) {
            set { copy(crumbs=path,picked=emptySet(),files=cached) }
        } else load(path)
    }
    fun favorite(f: CloudFile) = job {
        val id = s.profile!!.drive
        val old = s.favorites.find { it.id == f.id }
        if (old == null) dao.save(FavoriteEntity(id,f.id,f.name)) else dao.forget(old)
        val fav = dao.favorites(id)
        set { copy(favorites=fav) }
    }
    internal fun save(r: Rules, keys: Keys, page: SettingsPage? = null) = job {
        require(listOf(r.movie,r.series,r.special).all(Naming::valid)) { "Template · {title} … .{ext}" }
        require(FolderPlanner.valid(r.movieFolder) && FolderPlanner.valid(r.seriesFolder) &&
            FolderPlanner.valid(r.seasonFolder,true)) { "文件夹模板无效 · Invalid folder template" }
        val mergedKeys = withContext(Dispatchers.IO) {
            val persisted = vault.keys()
            mergeKeysForPage(page, persisted, keys)
        }
        if (r.aiAuto) require(mergedKeys.ai.isNotBlank() && mergedKeys.endpoint.toHttpUrl().isHttps) { "AI Key / HTTPS" }
        withContext(Dispatchers.IO) {
            if (page == null || page == SettingsPage.TMDB || page == SettingsPage.AI) {
                vault.saveKeys(mergedKeys)
            }
            dao.save(RuleEntity(json=codec.encodeToString(r)))
        }
        set { clearPreview().copy(rules=r,keys=mergedKeys,notice=R.string.settings_saved) }
        ensureCatalog(s.keys.tmdb, s.rules.language)
    }

    /** TMDB 测试连接通过且当前无待处理预览时立即落盘，防止测试成功后忘记点保存或切出后台丢失。 */
    internal fun persistVerifiedTmdb(tmdb: String) {
        val clean = tmdb.trim()
        if (clean.isBlank() || !s.loaded || s.plans.isNotEmpty() || clean == s.keys.tmdb) return
        viewModelScope.launch {
            try {
                val merged = withContext(Dispatchers.IO) {
                    val updated = mergeKeysForPage(SettingsPage.TMDB, vault.keys(), s.keys.copy(tmdb = clean))
                    vault.saveKeys(updated)
                    updated
                }
                set { copy(keys = merged) }
                ensureCatalog(merged.tmdb, s.rules.language)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                set { copy(error = e.reason()) }
            }
        }
    }
    private val queue by lazy { TaskQueue(getApplication<Application>()) }
    private val target = MutableStateFlow<Int?>(null)
    val destination = target.asStateFlow()
    fun openTaskPage(page: Int) { if (page in 1..2) target.value=page }
    fun navigated() { target.value=null }
    fun finishResult() {
        detail(null)
        target.value=2
    }

    private var running: TaskFiles? = null
    fun cancelTask() {
        val task = running ?: return
        if (s.stopping) return
        set { copy(stopping=true) }
        viewModelScope.launch {
            attempt { withContext(Dispatchers.IO) { task.stop() } }.onFailure { e ->
                set { copy(stopping=false,error=e.reason()) }
            }
        }
    }
    private suspend fun observe(task: TaskFiles, spec: TaskSpec): TaskResult {
        running=task
        set { copy(taskKind=spec.kind,stopping=false,batch=null,changes=emptyList(),progress=Progress(0,0,0,0,0)) }
        try {
            queue.observe(task) { p -> set { copy(progress=p) } }
            return withContext(Dispatchers.IO) {
                task.result() ?: TaskResult(batchId=spec.batchId(task.id),
                    error=getApplication<Application>().getString(R.string.task_interrupted))
            }
        } finally {
            running=null
            set { copy(taskKind=null,stopping=false,progress=null) }
        }
    }
    private suspend fun receive(task: TaskFiles, spec: TaskSpec, result: TaskResult, reload: Boolean) {
        check(spec.drive == s.profile?.drive && spec.account == s.account)
        vault.accounts().firstOrNull { it.key==spec.account }?.let { (provider as? AliyunDriveClient)?.adoptRefreshedToken(it) }
        if (result.expired) expired(spec.account)
        if (result.stopped) notifyUser(R.string.task_cancelled)
        if (result.error != null) set { copy(error=result.error) }
        if (spec.kind == TaskKind.SCAN && result.error == null && !result.stopped) {
            val done=result.plans
            val ids=done.filter { it.match==Match.EXACT && it.ready }.map { it.id }.toSet()
            set { copy(origin=spec.origin).rebuild(done,reset=true).copy(checked=ids) }
            if (done.isEmpty()) notifyUser(R.string.task_no_media)
        } else if (spec.kind != TaskKind.SCAN) {
            val batch = result.batchId?.let { database.history().batch(it) }
            if (batch != null && batch.drive==spec.drive) {
                reconcile(batch)
                set { clearPreview().copy(find=null) }
                show(batch)
                if (reload) attempt { load(s.crumbs) }.onFailure { e -> set { copy(error=error ?: e.reason()) } }
            }
        }
        // A background collector finishing the work does not mean the user saw it.
        set { copy(receipt=task.id.toString()) }
    }
    internal fun acknowledge(id: String) {
        if (s.receipt != id) return
        set { copy(receipt=null) }
        viewModelScope.launch(Dispatchers.IO) {
            // A newer task can prune the previous receipt while the activity resumes.
            attempt { TaskFiles(getApplication<Application>(),UUID.fromString(id)).acknowledge() }
        }
    }
    private suspend fun dispatch(spec: TaskSpec) {
        pauseFind()
        // Wait for a previously started backup promotion before issuing cloud changes.
        syncMutex.withLock { Unit }
        val task=queue.submit(spec)
        if (spec.kind==TaskKind.SCAN) set { clearPreview().copy(origin=spec.origin,batch=null) }
        val result=observe(task,spec)
        receive(task,spec,result,true)
    }
    fun scan() = job {
        val profile = requireNotNull(s.profile)
        require(s.keys.tmdb.isNotBlank()) { "TMDB API Key · Settings / 设置" }
        val query=s.find?.takeIf { it.entered==null }
        val origin=if (query!=null && !query.hereOnly) listOf(root) else s.crumbs
        val groups=if (query!=null) query.hits.filter { it.file.id in query.picked }.scanGroups()
            else listOf(ScanGroup(origin,s.files.filter { it.id in s.picked }))
        check(groups.any { it.items.isNotEmpty() })
        dispatch(TaskSpec(TaskKind.SCAN,s.account,profile.drive,s.rules,origin,groups=groups))
    }
    fun strict(value: Boolean) = job {
        val r = s.rules.copy(strict=value)
        dao.save(RuleEntity(json=codec.encodeToString(r)))
        val use = MatchUseCase(catalog)
        val list = s.plans.map { p ->
            if (p.show?.tv != true) p else attempt {
                val result = use.match(p.src,r,p.show,p.group)
                if (p.match != Match.EXACT) result.copy(match=Match.REVIEW) else result
            }.getOrElse { p.copy(target="",match=Match.REVIEW,note=it.reason()) }
        }
        set { rebuild(list,r).copy(checked=checked.intersect(list.filter { it.ready && it.match == Match.EXACT }.map { it.id }.toSet())) }
    }
    suspend fun search(q: String, tv: Boolean, byId: Boolean) = if (byId) listOf(catalog.details(q.toInt(),tv)) else catalog.search(q,tv)
    suspend fun groups(show: Show) = catalog.groups(show.id)
    suspend fun ai(p: Plan) = CompatibleResolver(s.keys).resolve(p.src.file.name)
    fun correct(p: Plan, show: Show, season: Int?, number: Int?, group: Group?, applyAll: Boolean, episodeOffset: Int = 0) = job {
        val use = MatchUseCase(catalog)
        val updated = s.plans.map { plan ->
            val same = applyAll && show.tv && (
                (p.show != null && plan.show?.id == p.show.id && plan.src.file.parent == p.src.file.parent) ||
                (plan.src.parsed.title.equals(p.src.parsed.title,true) &&
                    plan.src.parsed.season == p.src.parsed.season && plan.src.file.parent == p.src.file.parent)
            )
            if (plan.id != p.id && !same) plan else {
                val nextEp = if (plan.id == p.id) number
                else plan.src.parsed.episode?.let { (it + episodeOffset).coerceAtLeast(1) }
                val src = plan.src.copy(parsed=plan.src.parsed.copy(season=season,episode=nextEp))
                use.match(src,s.rules,show,group)
            }
        }
        val unique = use.disambiguate(updated,s.rules)
        val unchanged = unique.zip(s.plans).filter { (next,old) -> next == old && next.ready }.map { it.first.id }.toSet()
        val autoChecked = unique.filter { it.id == p.id && it.ready }.map { it.id }.toSet()
        set { rebuild(unique).copy(checked=checked.intersect(unchanged) + autoChecked) }
    }

    fun shiftShowEpisodes(show: Show, planIds: Set<String>, season: Int?, offset: Int, sequentialFrom: Int? = null) = job {
        val use = MatchUseCase(catalog)
        val comparator = DriveItemComparator(SortOption(SortField.NAME, SortDirection.ASC, false))
        val orderedIds = s.plans.filter { it.id in planIds }
            .sortedWith { a, b -> comparator.compare(a.src.file, b.src.file) }
            .mapIndexed { idx, plan -> plan.id to idx }.toMap()
        val updated = s.plans.map { plan ->
            val orderIndex = orderedIds[plan.id] ?: return@map plan
            val baseSeason = season ?: plan.episode?.season ?: plan.src.parsed.season ?: 1
            val nextEp = if (sequentialFrom != null) sequentialFrom + orderIndex
            else ((plan.episode?.number ?: plan.src.parsed.episode ?: (orderIndex + 1)) + offset).coerceAtLeast(1)
            val src = plan.src.copy(parsed = plan.src.parsed.copy(season = baseSeason, episode = nextEp))
            attempt { use.match(src, s.rules, show, plan.group) }
                .getOrElse { plan.copy(match = Match.REVIEW, target = "", note = it.reason()) }
        }
        val unique = use.disambiguate(updated, s.rules)
        val readyNow = unique.filter { it.id in planIds && it.ready && it.match == Match.EXACT }.map { it.id }.toSet()
        val kept = s.checked.filter { id -> id !in planIds && unique.any { it.id == id && it.ready } }.toSet()
        set { rebuild(unique).copy(checked = kept + readyNow) }
        notifyUser(R.string.batch_shift_done)
    }

    fun batchAiResolve() = job {
        require(s.keys.ai.isNotBlank()) { "AI API Key · Settings / 设置" }
        val targets = s.plans.filter { it.match != Match.EXACT }
        if (targets.isEmpty()) return@job
        val resolver = CompatibleResolver(s.keys)
        val use = MatchUseCase(catalog)
        var done = 0
        var ok = 0
        var failed = 0
        val total = targets.size
        set { copy(progress = Progress(0, total, 0, 0, 0)) }
        val resolved = mutableMapOf<String, Plan>()
        for (plan in targets) {
            val next = attempt {
                val guess = resolver.resolve(plan.src.file.name)
                use.match(plan.src.copy(parsed = guess), s.rules)
            }.getOrNull()
            if (next != null && next.ready) {
                resolved[plan.id] = next
                ok++
            } else {
                if (next != null) resolved[plan.id] = next
                failed++
            }
            done++
            set { copy(progress = Progress(done, total, ok, 0, failed)) }
        }
        val merged = s.plans.map { resolved[it.id] ?: it }
        val unique = use.disambiguate(merged, s.rules)
        val newChecked = unique.filter { it.id in resolved && it.ready }.map { it.id }.toSet()
        set { rebuild(unique).copy(checked = checked + newChecked, progress = null) }
        notifyUser(R.string.ai_batch_done)
    }

    fun toggleGroupPlans(ids: Set<String>) {
        if (s.busy || !s.rules.renameFiles) return
        val readyIds = s.plans.filter { it.id in ids && it.ready }.map { it.id }.toSet()
        if (readyIds.isEmpty()) return
        val allChecked = readyIds.all { it in s.checked }
        set { copy(checked = if (allChecked) checked - readyIds else checked + readyIds) }
    }
    private fun runner() = BatchRunner(dao,provider,catalog,s.profile!!.drive) { set { copy(progress=it) } }
    fun execute() = job { dispatch(s.applySpec()) }
    private suspend fun show(b: BatchEntity) {
        val rows = dao.entries(b.id)
        set { copy(batch=b,changes=rows) }
    }
    fun detail(b: BatchEntity?) {
        if (b == null) set { copy(batch=null,changes=emptyList()) }
        else job { show(b) }
    }
    fun rollback(b: BatchEntity, key: Long? = null) = job {
        val current = database.history().batch(b.id)
        require(current != null && current.drive == s.profile?.drive && current == b) {
            getApplication<Application>().getString(R.string.history_changed)
        }
        dispatch(TaskSpec(TaskKind.RESTORE,s.account,current.drive,s.rules,s.crumbs,batch=current,retry=key))
    }
}
