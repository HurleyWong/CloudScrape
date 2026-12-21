package com.cloudscrape.app.data

import com.cloudscrape.app.domain.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import java.util.UUID
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal class AliGrant(val refresh: String, val access: String = "", val nickname:String="", val avatar:String="")

internal suspend fun OpenListApi.unmount(id: Int) {
    require(id>0)
    // Deletes only a local storage definition.
    call("admin/storage/delete?id=$id", buildJsonObject {})
}

internal suspend fun OpenListApi.mount(grant: AliGrant, type: String, label: String, sort: SortOption = SortOption()): Account {
    require(type in setOf("resource","backup","default"))
    require(grant.refresh.isNotBlank())
    val key = "ol-"+UUID.randomUUID()
    val addition = buildJsonObject {
        put("drive_type",type); put("root_folder_id","root")
        put("refresh_token",grant.refresh)
        if (grant.access.isNotEmpty()) put("AccessToken",grant.access)
        // Driver ordering is a mount option. fs/list itself only takes page and path.
        put("order_by",sort.aliOrderBy); put("order_direction",sort.sortDirection.name)
        put("alipan_type","default"); put("use_online_api",true)
        put("api_url_address","https://api.oplist.org/alicloud/renewapi")
        put("remove_way","trash"); put("callback_concurrency",1)
        put("livp_download_format","jpeg")
    }
    val data = try {
        call("admin/storage/create",buildJsonObject {
            put("mount_path","/$key"); put("driver","AliyundriveOpen")
            put("cache_expiration",2); put("disable_index",true)
            put("addition",addition.toString())
        })
    } catch (e: ExpiredGrant) {
        e.mountId?.takeIf { it>0 }?.let { runCatching { unmount(it) } }
        throw e
    } catch (e: BridgeError) {
        e.mountId?.takeIf { it>0 }?.let { runCatching { unmount(it) } }
        throw e
    }
    return Account(key,"","",nickname=grant.nickname.ifBlank { label },avatar=grant.avatar,driveType=type,mountId=data.str("id").toInt().also { check(it>0) })
}

internal fun validSegment(value: String) = value.isNotBlank() && value!="." && value!=".." &&
    value.none { it=='/' || it=='\\' || it.isISOControl() }

// OpenList's list API exposes path, size and hash, not AliPan file_id.
// Keep a distinct journal identity across moves and reject a changed fingerprint.
internal class OpenListDrive(
    private val api: OpenListApi, private val account: Account, private val nodes: DocumentDao,
    private val interval: () -> Int
) : CloudDrive {
    private val drive=account.key.also { require(account.isOpenList && it.matches(Regex("ol-[a-zA-Z0-9-]+"))) }
    private val root="/$drive"
    private val reads=RequestGate(2) { 140 }
    private val writes=Mutex()
    private val DocumentNode.path get() = document.substringBefore('\n')
    private val DocumentNode.stamp get() = document.substringAfter('\n',"")
    private val DocumentNode.name get() = path.substringAfterLast('/')

    override suspend fun profile(): Profile {
        // Storage details are hidden by default in OpenList. Enable only the
        // metadata on this app's private socket, never the public HTTP service.
        attempt {
            val setting=api.call("admin/setting/get?key=hide_storage_details",buildJsonObject {})
            if (setting.str("value")=="true") {
                api.call("admin/setting/save",JsonObject(setting+("value" to JsonPrimitive("false"))))
            }
        }
        val info=attempt {
            val req=buildJsonObject { put("path",root) }
            val first=api.call("fs/get",req)
            if (first.obj("mount_details").isEmpty()) {
                delay(350)
                api.call("fs/get",req)
            } else first
        }.getOrNull()
        val space=info?.obj("mount_details")
        return Profile(drive,account.nickname,account.avatar,space?.str("used_space")?.toLongOrNull() ?: account.used,
            space?.str("total_space")?.toLongOrNull() ?: account.total)
    }
    private suspend fun node(id: String): DocumentNode {
        if (id=="root") return DocumentNode(drive,id,"",root)
        val item=checkNotNull(nodes.find(drive,id)) { "请重新扫描 · Rescan folder" }
        check(item.path.startsWith("$root/") && item.path.removePrefix("$root/").split('/').all(::validSegment))
        return item
    }

    private data class Item(val name: String, val size: Long, val folder: Boolean, val stamp: String,
        val createdAt: Long?, val updatedAt: Long?) {
        fun raw(dir: String) = "$dir/$name\n$stamp"
        fun file(id: String,parent: String) = CloudFile(id,parent,name,folder,size,createdAt,updatedAt)
    }

    private fun list(dir: String): Flow<List<Item>> = flow {
        var page=1
        var read=0
        val names=hashSetOf<String>()
        do {
            val body=buildJsonObject {
                put("path",dir); put("page",page); put("per_page",250); put("refresh",page==1)
            }
            var retries=0
            val data=reads.send {
                var response: JsonObject?=null
                while (response==null) {
                    try {
                        val result=api.call("fs/list",body)
                        if (result.str("provider") in listOf("","unknown")) throw BridgeError("云盘挂载未就绪 · Drive unavailable")
                        response=result
                    } catch (e: BridgeError) {
                        if (retries>=4 || e.message?.contains("Drive unavailable")!=true) throw e
                        delay(400L shl retries++)
                    }
                }
                response
            }
            val total=data.str("total").toInt()
            val files=(data["content"] as? JsonArray).orEmpty().map { element ->
                val obj=element.jsonObject
                val name=obj.str("name")
                check(validSegment(name) && names.add(name)) { "目录存在重名或异常路径，请先在云盘中检查 · Ambiguous path" }
                val size=obj.str("size").toLong()
                val folder=obj.str("is_dir").toBooleanStrict()
                val hash=obj.obj("hash_info").entries.firstOrNull { it.key.equals("sha1",true) }?.value?.jsonPrimitive?.contentOrNull
                val stamp=if (folder) "dir|"+(if (data.str("provider")=="AliyundriveOpen") obj.str("created") else "") else "$size|"+hash.orEmpty().ifBlank { obj.str("created") }
                Item(name,size,folder,stamp,driveTime(obj.str("created")),driveTime(obj.str("modified")))
            }
            read+=files.size
            check(read<=total && (files.isNotEmpty() || read==total)) { "目录有变动，请刷新 · Reload folder" }
            emit(files)
            page++
        } while (read<total)
    }

    override fun pages(parent: String) = flow {
        val dir=node(parent).path
        list(dir).collect { items ->
            if (items.isEmpty()) { emit(emptyList()); return@collect }
            val known=nodes.known(drive,items.flatMap {
                if (it.folder) listOf(it.raw(dir),"$dir/${it.name}\ndir") else listOf(it.raw(dir))
            }).associateBy { it.document }
            val rows=items.map { item ->
                val raw=item.raw(dir)
                val prior=known[raw] ?: if (item.folder) known["$dir/${item.name}\ndir"] else null
                DocumentNode(drive,prior?.id ?: UUID.randomUUID().toString(),parent,raw)
            }
            nodes.upsert(rows)
            emit(items.zip(rows) { item,row -> item.file(row.id,parent) })
        }
    }.flowOn(Dispatchers.IO)

    private suspend fun entries(dir: String) = list(dir).toList().flatten()
    private fun List<Item>.verify(n: DocumentNode): Item = checkNotNull(singleOrNull {
        it.name==n.name && (it.stamp==n.stamp || it.folder && n.stamp=="dir")
    }) { "源文件已变动，请重新扫描 · Source changed" }
    private fun List<Item>.vacant(name: String) {
        require(validSegment(name))
        check(none { it.name.equals(name,true) }) { "目标已存在，已阻止覆盖 · Name conflict" }
    }
    override suspend fun get(id: String): CloudFile {
        val item=node(id)
        return entries(item.path.substringBeforeLast('/')).verify(item).file(id,item.parent)
    }

    // Resolve both source and destination from fresh data. Never retry a write with an
    // unknown outcome or let an ignore-conflict preference overwrite another file.
    private suspend fun change(id: String, target: String?=null, newName: String?=null) = writes.withLock {
        val old=node(id)
        delay(interval().coerceAtLeast(300).toLong())
        val source=old.path.substringBeforeLast('/')
        val files=entries(source)
        val actual=files.verify(old)
        require(id!="root" && (!actual.folder || newName!=null))
        val parent=target ?: old.parent
        val dest=node(parent).path
        val name=newName ?: old.name
        if (dest==source && name==old.name) return@withLock
        (if (source==dest) files else entries(dest)).vacant(name)
        if (newName!=null) api.call("fs/rename",buildJsonObject {
            put("path",old.path); put("name",name); put("overwrite",false)
        }) else api.call("fs/move",buildJsonObject {
            put("src_dir",source); put("dst_dir",dest); putJsonArray("names") { add(old.name) }
            put("overwrite",false); put("skip_existing",false)
        })
        val updated=old.copy(parent=parent,document="$dest/$name\n${old.stamp}")
        withContext(NonCancellable) {
            if (actual.folder) nodes.relocate(updated,old.path,updated.path) else nodes.remap(updated)
        }
        entries(dest).verify(updated)
        Unit
    }
    override suspend fun move(id: String, parent: String, ignore: Boolean) = change(id,target=parent)
    override suspend fun rename(id: String, name: String, ignore: Boolean) = change(id,newName=name)

    override suspend fun trash(id: String) = writes.withLock {
        require(id.isNotBlank() && id!="root")
        val n=node(id)
        val dir=n.path.substringBeforeLast('/')
        val storage=api.call("admin/storage/get?id=${account.mountId}",buildJsonObject {})
        check(storage.str("driver")=="AliyundriveOpen" && storage.str("mount_path")==root &&
            storage.str("remove_way")=="trash") { "无法确认回收站设置，已取消 · Trash unavailable" }
        delay(interval().coerceAtLeast(300).toLong())
        val src=entries(dir).verify(n)
        check(!src.folder || n.stamp.startsWith("dir|")) { "请刷新目录后再试 · Refresh before removal" }
        api.call("fs/remove",buildJsonObject {
            put("dir",dir); putJsonArray("names") { add(n.name) }; put("follow_seed",false)
        })
        withContext(NonCancellable) { nodes.evict(drive,id,n.path) }
    }

    override suspend fun download(id: String): ByteArray {
        val n=node(id)
        val data=api.call("fs/get",buildJsonObject { put("path",n.path) })
        check(!data.str("is_dir").toBoolean() && data.str("name")==n.name)
        val link=data.str("raw_url")
        val url=link.toHttpUrlOrNull()
        if (url!=null && url.host=="localhost" && url.encodedPath=="/p"+n.path) {
            val query=url.encodedQuery?.let { "?$it" }.orEmpty()
            return api.call(url.encodedPath+query,buildJsonObject {}).str("history").toByteArray()
        }
        return downloadHistory(link)
    }

    private suspend fun create(parent: String,name: String,bytes: ByteArray?): String = writes.withLock {
        val dir=node(parent).path
        delay(interval().coerceAtLeast(300).toLong())
        entries(dir).vacant(name)
        val dest="$dir/$name"
        if (bytes==null) api.call("fs/mkdir",buildJsonObject { put("path",dest) })
        else api.call("fs/put",buildJsonObject {},dest to bytes)
        val item=entries(dir).single { it.name==name && it.folder==(bytes==null) }
        val raw=item.raw(dir)
        val id=nodes.known(drive,listOf(raw)).singleOrNull()?.id ?: UUID.randomUUID().toString()
        nodes.remap(DocumentNode(drive,id,parent,raw))
        id
    }
    override suspend fun createFolder(parent: String,name: String) = create(parent,name,null)
    override suspend fun upload(parent: String,name: String,bytes: ByteArray) = create(parent,name,bytes)
}
