package com.cloudscrape.app.data

import com.cloudscrape.app.domain.*
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.*
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.HttpException
import retrofit2.http.*

internal val SortOption.aliOrderBy: String get() = when (sortField) {
    SortField.NAME, SortField.TYPE -> "name"
    SortField.CREATED_AT -> "created_at"
    SortField.UPDATED_AT -> "updated_at"
    SortField.SIZE -> "size"
}

const val ALI = "https://openapi.alipan.com/"
interface AliApi {
    @POST("oauth/access_token") suspend fun token(@Body fields: Map<String,String>): TokenDto
    @POST("adrive/v1.0/user/getDriveInfo") suspend fun drive(@Header("Authorization") auth: String, @Body data: JsonObject): DriveDto
    @POST("adrive/v1.0/user/getSpaceInfo") suspend fun space(@Header("Authorization") auth: String, @Body data: JsonObject): SpaceDto
    @POST("adrive/v1.0/openFile/list") suspend fun list(@Header("Authorization") auth: String, @Body data: JsonObject): PageDto
    @POST("adrive/v1.0/openFile/search") suspend fun search(@Header("Authorization") auth: String, @Body data: JsonObject): PageDto
    @POST("adrive/v1.0/openFile/get") suspend fun get(@Header("Authorization") auth: String, @Body data: JsonObject): FileDto
    @POST("adrive/v1.0/openFile/create") suspend fun create(@Header("Authorization") auth: String, @Body data: JsonObject): FileDto
    @POST("adrive/v1.0/openFile/update") suspend fun update(@Header("Authorization") auth: String, @Body data: JsonObject): JsonObject
    @POST("adrive/v1.0/openFile/move") suspend fun move(@Header("Authorization") auth: String, @Body data: JsonObject): JsonObject
    @POST("adrive/v1.0/openFile/complete") suspend fun complete(@Header("Authorization") auth: String, @Body data: JsonObject): JsonObject
    @POST("adrive/v1.0/openFile/recyclebin/trash") suspend fun trash(@Header("Authorization") auth: String, @Body data: JsonObject): Unit
    @POST("adrive/v1.0/openFile/getDownloadUrl") suspend fun url(@Header("Authorization") auth: String, @Body data: JsonObject): JsonObject
    @PUT suspend fun part(@Url url: String, @Body bytes: RequestBody): Unit
}

class AliyunDriveClient(
    initial: Account, private val persist: (Account) -> Unit,
    interval: () -> Int = { 400 }, private val api: AliApi = service(ALI)
) : CloudDrive {
    @Volatile private var account = initial
    internal fun adoptRefreshedToken(saved: Account) {
        if (saved.key == account.key && saved.remoteId == account.remoteId) account = saved
    }
    private val refreshLock = Mutex()
    private val writes = RequestGate(1) { interval().coerceIn(300,5000) }
    private val reads = RequestGate(3) { 120 }
    private val auth = RequestGate(1) { 500 }
    private lateinit var driveId: String

    companion object {
        fun authorization(client: String, redirect: String, state: String, challenge: String) =
            (ALI+"oauth/authorize").toHttpUrl().newBuilder().addQueryParameter("client_id",client)
                .addQueryParameter("redirect_uri",redirect).addQueryParameter("response_type","code")
                .addQueryParameter("scope","user:base,file:all:read,file:all:write")
                .addQueryParameter("state",state)
                .addQueryParameter("code_challenge",challenge)
                .addQueryParameter("code_challenge_method","S256").build().toString()
    }

    private suspend fun exchange(fields: Map<String,String>): String {
        val data = fields.toMutableMap()
        data["client_id"] = account.client
        if (account.secret.isNotBlank()) data["client_secret"] = account.secret
        val response = try { auth.send { api.token(data) } } catch (e: HttpException) {
            if (fields["grant_type"]=="refresh_token" && e.code() in listOf(400,401)) throw ExpiredGrant()
            throw e
        }
        require(response.access_token.isNotBlank()) { "No access token" }
        val rotated = account.copy(access = response.access_token, refresh = response.refresh_token.ifBlank { account.refresh },
            until = System.currentTimeMillis() + response.expires_in * 1000)
        persist(rotated)
        account = rotated
        return rotated.access
    }
    suspend fun authorize(code: String, redirect: String, verifier: String = "") = refreshLock.withLock {
        val params = mutableMapOf("grant_type" to "authorization_code","code" to code,"redirect_uri" to redirect)
        if (verifier.isNotEmpty()) params["code_verifier"] = verifier
        exchange(params)
    }
    private suspend fun token(rejected: String? = null): String = refreshLock.withLock {
        val a = account
        if (a.access.isNotEmpty() && a.access != rejected && a.until > System.currentTimeMillis()+90000) a.access
        else {
            if (a.refresh.isEmpty()) throw ExpiredGrant()
            exchange(mapOf("grant_type" to "refresh_token","refresh_token" to a.refresh))
        }
    }
    private suspend fun <T> request(write: Boolean = false, call: suspend (String) -> T): T {
        val gate = if (write) writes else reads
        val value = token()
        return try { gate.send { call("Bearer $value") } } catch (e: HttpException) {
            val tokenRejected=e.code()==401 || (e.code()==403 &&
                runCatching { e.response()?.errorBody()?.source()?.peek()?.readUtf8() }.getOrNull()?.let {
                    it.contains("AccessTokenExpired") || it.contains("AccessTokenInvalid")
                }==true)
            if (!tokenRejected) throw e
            val renewed = token(value)
            try { gate.send { call("Bearer $renewed") } }
            catch (retry: HttpException) { if (retry.code()==401) throw ExpiredGrant() else throw retry }
        }
    }
    private fun body(block: JsonObjectBuilder.() -> Unit) = buildJsonObject { put("drive_id",driveId); block() }
    override suspend fun profile(): Profile {
        val data = request { api.drive(it,buildJsonObject {}) }
        driveId = when (account.driveType) {
            "backup" -> data.backup_drive_id
            "resource" -> data.resource_drive_id
            else -> data.default_drive_id
        }
        check(driveId.isNotBlank()) { "Drive unavailable" }
        val space = attempt { request { api.space(it,buildJsonObject {}) }.personal_space_info }.getOrDefault(SpaceDetail())
        account = account.copy(nickname = data.name.ifBlank { "AliPan" },avatar=data.avatar,used=space.used_size,total=space.total_size,remoteId=driveId,expired=false)
        persist(account)
        return Profile(driveId,account.nickname,data.avatar,space.used_size,space.total_size)
    }
    override fun pages(parent: String) = browsePages(parent, SortOption())

    override fun browsePages(parent: String, sort: SortOption) = flow {
        var marker = ""
        val seen = hashSetOf<String>()
        do {
            check(seen.add(marker)) { "Repeated page marker" }
            val page = request { api.list(it,body {
                put("parent_file_id",parent); put("limit",100); put("marker",marker)
                put("order_by",sort.aliOrderBy); put("order_direction",sort.sortDirection.name)
            }) }
            emit(page.items.map(FileDto::file))
            marker = page.next_marker
        } while (marker.isNotEmpty())
    }
    fun searchFiles(keyword: String, parent: String? = null) = flow {
        val term = keyword.trim()
        require(term.isNotEmpty())
        // Only quote values; no user-supplied query expressions.
        val query = buildString {
            if (parent != null) append("parent_file_id = ").append(JsonPrimitive(parent)).append(" and ")
            append("name match ").append(JsonPrimitive(term))
        }
        val markers = hashSetOf<String>()
        var marker = ""
        do {
            check(markers.add(marker)) { "Repeated search marker" }
            val response = request { token -> api.search(token,body {
                put("query",query)
                put("marker",marker)
                put("limit",100)
            }) }
            emit(response.items.map(FileDto::file).filter { parent == null || it.parent == parent })
            marker = response.next_marker
        } while (marker.isNotEmpty())
    }

    override suspend fun get(id: String) = request { api.get(it,body { put("file_id",id) }) }.file()
    override suspend fun createFolder(parent: String, name: String): String {
        val folder = request(true) { api.create(it,body {
            put("parent_file_id",parent); put("name",name); put("type","folder"); put("check_name_mode","refuse")
        }) }
        check(!folder.exist && folder.file_id.isNotBlank()) { "Folder conflict" }
        return folder.file_id
    }
    override suspend fun rename(id: String, name: String, ignore: Boolean) {
        request(true) { api.update(it,body {
            put("file_id",id); put("name",name); put("check_name_mode",if (ignore) "ignore" else "refuse")
        }) }
    }
    override suspend fun move(id: String, parent: String, ignore: Boolean) {
        request(true) { api.move(it,body {
            put("file_id",id); put("to_parent_file_id",parent); put("to_drive_id",driveId)
            put("check_name_mode",if (ignore) "ignore" else "refuse")
        }) }
    }
    override suspend fun trash(id: String) {
        require(id.isNotBlank() && id!="root")
        request(true) { api.trash(it,body { put("file_id",id) }) }
    }
    override suspend fun download(id: String): ByteArray {
        val result=request { api.url(it,body { put("file_id",id); put("expire_sec",600) }) }
        return downloadHistory(result.str("url"))
    }
    override suspend fun upload(parent: String, name: String, bytes: ByteArray): String {
        require(bytes.size in 1..8_388_608)
        val start = request(true) { api.create(it,body {
            put("parent_file_id",parent); put("name",name); put("type","file")
            put("size",bytes.size); put("check_name_mode","refuse")
            putJsonArray("part_info_list") { addJsonObject { put("part_number",1) } }
        }) }
        check(!start.exist) { "Upload conflict" }
        if (!start.rapid_upload) {
            val url = start.part_info_list.single().upload_url
            require(url.toHttpUrl().isHttps)
            writes.send { api.part(url,bytes.toRequestBody()) }
            request(true) { api.complete(it,body { put("file_id",start.file_id); put("upload_id",start.upload_id) }) }
        }
        return start.file_id
    }
}
