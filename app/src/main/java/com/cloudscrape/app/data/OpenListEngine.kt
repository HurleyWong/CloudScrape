@file:Suppress("DEPRECATION")
package com.cloudscrape.app.data

import android.app.Application
import android.net.LocalSocket
import android.net.LocalSocketAddress
import androidx.security.crypto.EncryptedFile
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import okio.Buffer
import okio.BufferedSource
import okio.buffer
import okio.source
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit

internal fun JsonObject.str(name: String) = (get(name) as? JsonPrimitive)?.contentOrNull.orEmpty()
internal fun JsonObject.obj(name: String) = get(name) as? JsonObject ?: JsonObject(emptyMap())
internal open class BridgeError(message: String, val mountId: Int? = null) : IllegalStateException(message)

internal interface OpenListApi {
    suspend fun call(route: String, body: JsonObject, upload: Pair<String,ByteArray>? = null): JsonObject
}

// One local OpenList CLI per application. No loopback server or exposed admin UI.
internal class OpenListEngine(private val app: Application, private val vault: Vault) : OpenListApi {
    companion object {
        private var instance: OpenListEngine?=null
        @Synchronized fun shared(context: Application,vault: Vault): OpenListEngine =
            instance ?: OpenListEngine(context,vault).also { instance=it }
    }

    private val dir = File(app.noBackupFilesDir,"op")
    private val socket = File(dir,"api.sock")
    private val cli = File(app.applicationInfo.nativeLibraryDir,"libopenlist.so")
    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var timer: Job? = null
    private var child: Process? = null
    private var session = ""

    // Keep the engine database private while SQLite is running. Seal it after a clean stop.
    private val db = File(dir,"data.db")
    private val sealed = File(dir,"data.sealed")
    private fun encrypted() = EncryptedFile.Builder(app,sealed,
        MasterKey.Builder(app).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedFile.FileEncryptionScheme.AES256_GCM_HKDF_4KB).build()
    private fun unseal() {
        if (sealed.isFile && !db.exists()) {
            val temp = File(dir,"data.temp")
            encrypted().openFileInput().use { input -> temp.outputStream().use { input.copyTo(it) } }
            check(temp.renameTo(db))
        }
        if (db.isFile && sealed.exists()) check(sealed.delete())
    }
    private fun seal() {
        if (!db.isFile || dir.listFiles().orEmpty().any { it.name.startsWith("data.db-") && it.length()>0 }) return
        if (sealed.exists() && !sealed.delete()) return
        encrypted().openFileOutput().use { out -> db.inputStream().use { it.copyTo(out) } }
        db.delete()
    }

    private fun request(route: String, body: JsonObject, upload: Pair<String,ByteArray>? = null): JsonObject {
        val setting="admin/setting/get?key=hide_storage_details"
        val save="admin/setting/save"
        if (route==save) require(body.str("key")=="hide_storage_details" && body.str("value")=="false")
        // OpenList may return an internal signed proxy path instead of a download
        // URL. It is reachable only on our existing private Unix socket.
        val localBackup=route.matches(Regex("""/p/ol-[A-Za-z0-9-]+/CloudScrapeBackup/history_(backup|previous|upload_[0-9a-f-]+)\.json(\?sign=[^#\s]+)?"""))
        val bytes = if (localBackup) byteArrayOf() else upload?.second ?: (if (route==save) JsonArray(listOf(body)) else body).toString().toByteArray()
        require(localBackup || route in setOf(setting,save,"auth/login","admin/storage/create","fs/list","fs/get","fs/remove","fs/rename","fs/move","fs/mkdir","fs/put") ||
            route.matches(Regex("admin/storage/(delete|get)[?]id=[1-9][0-9]*")))
        val endpoint=if (localBackup) route else "/api/$route"
        val method = if (localBackup || route==setting || route.startsWith("admin/storage/get?")) "GET" else if (upload==null) "POST" else "PUT"
        val headers = buildString {
            append("$method $endpoint HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n")
            if (session.isNotEmpty()) append("Authorization: $session\r\n")
            if (upload != null) {
                val path = URLEncoder.encode(upload.first,"UTF-8").replace("+","%20")
                append("File-Path: $path\r\nOverwrite: false\r\nContent-Type: application/octet-stream\r\n")
            } else append("Content-Type: application/json\r\n")
            append("Content-Length: ${bytes.size}\r\n\r\n")
        }
        val raw = LocalSocket().use { channel ->
            channel.connect(LocalSocketAddress(socket.path,LocalSocketAddress.Namespace.FILESYSTEM))
            channel.soTimeout = 75000
            channel.outputStream.apply { write(headers.toByteArray()); write(bytes); flush() }
            readResponse(channel.inputStream.source().buffer())
        }
        if (localBackup) return buildJsonObject { put("history",raw) }
        val response = runCatching { codec.parseToJsonElement(raw).jsonObject }.getOrNull()
            ?: throw BridgeError("OpenList 响应异常 · Invalid response")
        val code = response.str("code")
        val data = response.obj("data")
        if (code != "200") {
            val message = response.str("message").lowercase()
            // Only emit categories. Drivers can include credentials in raw messages.
            val safe = when {
                "token" in message || "unauthorized" in message -> throw ExpiredGrant(data.str("id").toIntOrNull())
                code=="401" -> "OpenList 会话失效，请重试 · Session expired"
                code=="403" -> "权限不足或文件已存在 · Access denied or file exists"
                "too many" in message || "429" in message -> "云盘限流，请稍后刷新 · Rate limited"
                "exist" in message || "conflict" in message -> "文件名冲突 · Name conflict"
                "lookup " in message || "timeout" in message || "dial " in message || "tls" in message ->
                    "无法访问云盘，请检查网络后重试 · Check network"
                "storage" in message -> "云盘挂载未就绪，请稍后重试 · Drive unavailable"
                else -> "OpenList 无法完成操作，请检查授权和所选盘 · Check authorization and drive"
            }
            throw BridgeError(safe,data.str("id").toIntOrNull())
        }
        if (route.startsWith("admin/storage/get?")) {
            // Only expose storage policy, never the driver's credentials.
            val policy=runCatching { codec.parseToJsonElement(data.str("addition")).jsonObject.str("remove_way") }.getOrNull()
            return buildJsonObject {
                put("mount_path",data.str("mount_path")); put("driver",data.str("driver")); put("remove_way",policy)
            }
        }
        return data
    }

    private suspend fun ensureRunning() {
        if (session.isNotEmpty() && child?.isAlive==true) return
        session=""
        val password = vault.read("openlist.password").ifBlank {
            UUID.randomUUID().toString().also { vault.put("openlist.password",it) }
        }
        fun login() {
            session=request("auth/login",buildJsonObject {
                put("username","admin"); put("password",password)
            }).str("token")
            check(session.isNotBlank()) { "OpenList 登录失败 · Engine login failed" }
        }
        // Reattach if Android restarted the UI but the original process still owns the socket.
        if (socket.exists()) {
            try { login(); return } catch (_: IOException) {
                if (child?.isAlive == true) throw BridgeError("OpenList 暂时无响应 · Try again")
                socket.delete()
            }
        }
        check(cli.canExecute()) { "缺少 ARM64 云盘组件，请重新安装 · Reinstall ARM64 package" }
        if (child?.isAlive == true) throw BridgeError("OpenList 正在启动，请重试 · Engine busy")
        dir.mkdirs()
        unseal()
        val settings = buildJsonObject {
            put("force",true)
            putJsonObject("scheme") {
                put("address","127.0.0.1"); put("http_port",-1); put("https_port",-1)
                put("unix_file",socket.path); put("unix_file_perm","600")
            }
            for (name in listOf("log","s3","ftp","sftp","mcp")) putJsonObject(name) { put("enable",false) }
            put("tls_insecure_skip_verify",false)
        }
        File(dir,"config.json").writeText(settings.toString())
        val p = ProcessBuilder(cli.path,"--data",dir.path,"server").directory(dir)
            .redirectErrorStream(true).redirectOutput(File("/dev/null")).apply {
                environment()["OPENLIST_ADMIN_PASSWORD"]=password
                environment()["TMPDIR"]=app.cacheDir.path
                environment()["HOME"]=dir.path
            }.start()
        child=p
        repeat(120) {
            if (!p.isAlive) throw BridgeError("OpenList 启动失败 · Engine exited (${p.exitValue()})")
            if (socket.exists()) {
                try { login(); return } catch (_: IOException) { /* listener warming up */ }
            }
            delay(100)
        }
        throw BridgeError("OpenList 启动超时 · Engine startup timed out")
    }

    override suspend fun call(route: String, body: JsonObject, upload: Pair<String,ByteArray>?): JsonObject =
        withContext(Dispatchers.IO) {
            lock.withLock {
                timer?.cancel()
                try {
                    ensureRunning()
                    request(route,body,upload)
                } catch (e: Exception) {
                    if (e is IOException || e is BridgeError) session=""
                    throw e
                } finally {
                    timer=scope.launch { delay(120000); stop() }
                }
            }
        }

    suspend fun stop() = withContext(Dispatchers.IO) {
        lock.withLock {
            val p = child ?: return@withLock
            session=""
            p.destroy()
            if (p.waitFor(5,TimeUnit.SECONDS)) {
                child=null
                socket.delete()
                runCatching { seal() }
            }
        }
    }
}

// Go's net/http returns either Content-Length or chunked responses.
internal fun readResponse(input: BufferedSource): String {
    val max = 16L*1024*1024
    require(input.readUtf8LineStrict(4096).startsWith("HTTP/1.1 200"))
    var length: Long? = null
    var chunked = false
    while (true) {
        val header = input.readUtf8LineStrict(8192)
        if (header.isEmpty()) break
        when(header.substringBefore(':').lowercase()) {
            "content-length" -> length=header.substringAfter(':').trim().toLong()
            "transfer-encoding" -> chunked=header.contains("chunked",true)
        }
    }
    if (!chunked) {
        val n = checkNotNull(length)
        require(n in 0..max)
        return input.readUtf8(n)
    }
    val buffer = Buffer()
    while (true) {
        val n = input.readUtf8LineStrict(128).substringBefore(';').trim().toLong(16)
        if (n==0L) return buffer.readUtf8()
        require(n in 1..max-buffer.size)
        input.readFully(buffer,n)
        require(input.readUtf8LineStrict(2).isEmpty())
    }
}
