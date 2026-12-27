package com.cloudscrape.app.data

import com.cloudscrape.app.domain.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.IOException
import java.io.StringReader
import java.net.URLDecoder
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import javax.xml.parsers.DocumentBuilderFactory

internal class WebDavDrive(
    private val account: Account,
    private val nodes: DocumentDao,
    private val interval: () -> Int,
    private val client: OkHttpClient = http,
    private val allowInsecure: Boolean = false
) : CloudStorageProvider {
    private val drive = account.key.also { require(account.isWebDav && it.isNotBlank()) }
    private val baseUrl: HttpUrl = run {
        val raw = account.client.trim().trimEnd('/')
        val parsed = raw.toHttpUrl()
        require(parsed.isHttps || allowInsecure) { "WebDAV 仅支持 HTTPS 地址 · HTTPS URL required" }
        parsed
    }
    private val basePath = baseUrl.encodedPath.trimEnd('/')
    private val authHeader = if (account.secret.isNotEmpty() || account.refresh.isNotEmpty())
        Credentials.basic(account.secret, account.refresh, Charsets.UTF_8) else null
    private val reads = RequestGate(3) { 80 }
    private val writes = Mutex()

    private fun urlFor(relativePath: String, directory: Boolean = false): HttpUrl {
        val builder = baseUrl.newBuilder()
        relativePath.split('/').filter(String::isNotBlank).forEach { segment ->
            require(validSegment(segment)) { "无效路径 · Invalid path" }
            builder.addPathSegment(segment)
        }
        val built = builder.build()
        return if (directory && !built.encodedPath.endsWith("/")) {
            built.newBuilder().addPathSegment("").build()
        } else built
    }

    private fun Request.Builder.authenticated(): Request.Builder = apply {
        authHeader?.let { header("Authorization", it) }
    }

    private suspend fun node(id: String): DocumentNode {
        if (id == "root") return DocumentNode(drive, "root", "", "")
        val item = checkNotNull(nodes.find(drive, id)) { "请重新扫描 · Rescan folder" }
        val clean = item.document
        check(clean.isEmpty() || (clean.startsWith("/") && clean.drop(1).split('/').all(::validSegment)))
        return item
    }

    private data class DavItem(
        val relPath: String, val name: String, val folder: Boolean,
        val size: Long, val createdAt: Long?, val updatedAt: Long?
    )

    private fun parseHttpDate(raw: String): Long? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        return runCatching { ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull()
            ?: driveTime(text)
    }

    private fun decodeHrefPath(href: String): String {
        val pathOnly = runCatching {
            if (href.startsWith("http://", true) || href.startsWith("https://", true))
                href.toHttpUrl().encodedPath
            else href.substringBefore('?').substringBefore('#')
        }.getOrDefault(href)
        val trimmed = pathOnly.trimEnd('/')
        val decodedBase = URLDecoder.decode(basePath.replace("+", "%2B"), "UTF-8").trimEnd('/')
        val decodedFull = URLDecoder.decode(trimmed.replace("+", "%2B"), "UTF-8").trimEnd('/')
        val relative = when {
            decodedBase.isEmpty() -> decodedFull
            decodedFull.equals(decodedBase, ignoreCase = false) -> ""
            decodedFull.startsWith("$decodedBase/") -> decodedFull.removePrefix(decodedBase)
            else -> return ""
        }
        return relative.trimEnd('/')
    }

    private fun parseMultiStatus(xml: String, targetRelPath: String): List<DavItem> {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            isExpandEntityReferences = false
        }
        val doc = factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        val responses = doc.getElementsByTagNameNS("*", "response")
        val targetNorm = targetRelPath.trimEnd('/')
        val results = mutableListOf<DavItem>()
        val seenNames = hashSetOf<String>()

        fun Element.firstChildText(local: String): String {
            val list = getElementsByTagNameNS("*", local)
            return if (list.length > 0) list.item(0).textContent.orEmpty().trim() else ""
        }

        for (i in 0 until responses.length) {
            val el = responses.item(i) as? Element ?: continue
            val href = el.firstChildText("href")
            if (href.isBlank()) continue
            val rel = decodeHrefPath(href)
            if (rel == targetNorm || rel.isEmpty()) continue
            val expectedPrefix = if (targetNorm.isEmpty()) "/" else "$targetNorm/"
            if (!rel.startsWith(expectedPrefix)) continue
            val remainder = rel.removePrefix(expectedPrefix)
            if ('/' in remainder || !validSegment(remainder)) continue
            if (!seenNames.add(remainder)) continue

            val resourceType = el.getElementsByTagNameNS("*", "resourcetype")
            val isCollection = (resourceType.length > 0 &&
                (resourceType.item(0) as? Element)?.getElementsByTagNameNS("*", "collection")?.length ?: 0 > 0) ||
                href.trimEnd().endsWith("/")
            val size = el.firstChildText("getcontentlength").toLongOrNull() ?: 0L
            val modified = parseHttpDate(el.firstChildText("getlastmodified"))
            val created = driveTime(el.firstChildText("creationdate"))
            results += DavItem(rel, remainder, isCollection, if (isCollection) 0L else size, created, modified)
        }
        return results
    }

    private fun checkStatus(code: Int, action: String) {
        when (code) {
            in 200..299 -> return
            401 -> throw IllegalStateException("WebDAV 账号或密码无效 · Invalid WebDAV credentials")
            403 -> throw IllegalStateException("WebDAV 无访问权限 · Permission denied")
            404 -> throw java.io.FileNotFoundException("文件或目录不存在 · Not found ($action)")
            405 -> throw IllegalStateException("WebDAV 服务器不支持此操作 · Method not allowed ($action)")
            409, 412 -> throw IllegalStateException("目标已存在或路径冲突 · Conflict ($action)")
            else -> throw IOException("WebDAV $action failed: HTTP $code")
        }
    }

    private suspend fun propfind(relPath: String, depth: Int): String = withContext(Dispatchers.IO) {
        reads.send {
            val body = """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/><d:getcontentlength/><d:getlastmodified/><d:creationdate/></d:prop></d:propfind>"""
                .toRequestBody("application/xml; charset=utf-8".toMediaType())
            val req = Request.Builder()
                .url(urlFor(relPath, directory = depth > 0 || relPath.isEmpty()))
                .method("PROPFIND", body)
                .header("Depth", depth.toString())
                .authenticated()
                .build()
            client.newCall(req).execute().use { resp ->
                checkStatus(resp.code, "PROPFIND")
                resp.body?.string().orEmpty()
            }
        }
    }

    override suspend fun profile(): Profile {
        propfind("", 0)
        return Profile(drive, account.nickname.ifBlank { baseUrl.host })
    }

    private suspend fun listItems(relPath: String): List<DavItem> {
        val xml = propfind(relPath, 1)
        return parseMultiStatus(xml, relPath)
    }

    override fun pages(parent: String): Flow<List<CloudFile>> = flow {
        val parentNode = node(parent)
        val items = listItems(parentNode.document)
        if (items.isEmpty()) {
            emit(emptyList())
            return@flow
        }
        val known = nodes.known(drive, items.map { it.relPath }).associateBy { it.document }
        val mapped = items.map { item ->
            val old = known[item.relPath]
            old?.copy(parent = parent) ?: DocumentNode(drive, UUID.randomUUID().toString(), parent, item.relPath)
        }
        val changed = mapped.filter { known[it.document] != it }
        if (changed.isNotEmpty()) nodes.upsert(changed)
        emit(items.zip(mapped) { item, n ->
            CloudFile(n.id, parent, item.name, item.folder, item.size, item.createdAt, item.updatedAt)
        })
    }.flowOn(Dispatchers.IO)

    override suspend fun get(id: String): CloudFile = withContext(Dispatchers.IO) {
        val n = node(id)
        if (id == "root") return@withContext CloudFile("root", "", "/", true)
        val parentRel = n.document.substringBeforeLast('/', "")
        val item = listItems(parentRel).singleOrNull { it.relPath == n.document }
            ?: throw java.io.FileNotFoundException("文件已变动，请刷新 · Source changed")
        CloudFile(id, n.parent, item.name, item.folder, item.size, item.createdAt, item.updatedAt)
    }

    private suspend fun ensureVacant(parentRel: String, name: String) {
        require(validSegment(name))
        val existing = listItems(parentRel)
        check(existing.none { it.name.equals(name, true) }) { "目标已存在，已阻止覆盖 · Name conflict" }
    }

    private suspend fun relocate(id: String, targetParentId: String?, newName: String?) = writes.withLock {
        withContext(Dispatchers.IO) {
            require(id != "root")
            val old = node(id)
            delay(interval().coerceAtLeast(150).toLong())
            val oldParentRel = old.document.substringBeforeLast('/', "")
            val oldName = old.document.substringAfterLast('/')
            val sourceItems = listItems(oldParentRel)
            val actual = sourceItems.singleOrNull { it.relPath == old.document }
                ?: error("源文件已变动，请刷新 · Source changed")
            val destParentId = targetParentId ?: old.parent
            val destParentRel = node(destParentId).document
            val targetName = newName ?: oldName
            val destRel = if (destParentRel.isEmpty()) "/$targetName" else "$destParentRel/$targetName"
            if (destRel == old.document) return@withContext
            val targetItems = if (destParentRel == oldParentRel) sourceItems else listItems(destParentRel)
            check(targetItems.none { it.name.equals(targetName, true) }) { "目标已存在，已阻止覆盖 · Name conflict" }
            val destUrl = urlFor(destRel, directory = actual.folder).toString()
            val req = Request.Builder()
                .url(urlFor(old.document, directory = actual.folder))
                .method("MOVE", null)
                .header("Destination", destUrl)
                .header("Overwrite", "F")
                .authenticated()
                .build()
            client.newCall(req).execute().use { resp -> checkStatus(resp.code, "MOVE") }
            val updated = old.copy(parent = destParentId, document = destRel)
            withContext(NonCancellable) {
                if (actual.folder) nodes.relocate(updated, old.document, destRel) else nodes.remap(updated)
            }
        }
    }

    override suspend fun move(id: String, parent: String, ignore: Boolean) = relocate(id, parent, null)
    override suspend fun rename(id: String, name: String, ignore: Boolean) = relocate(id, null, name)

    override suspend fun createFolder(parent: String, name: String): String = writes.withLock {
        withContext(Dispatchers.IO) {
            val parentRel = node(parent).document
            delay(interval().coerceAtLeast(150).toLong())
            ensureVacant(parentRel, name)
            val rel = if (parentRel.isEmpty()) "/$name" else "$parentRel/$name"
            val req = Request.Builder()
                .url(urlFor(rel, directory = true))
                .method("MKCOL", null)
                .authenticated()
                .build()
            client.newCall(req).execute().use { resp -> checkStatus(resp.code, "MKCOL") }
            val id = nodes.known(drive, listOf(rel)).singleOrNull()?.id ?: UUID.randomUUID().toString()
            withContext(NonCancellable) { nodes.remap(DocumentNode(drive, id, parent, rel)) }
            id
        }
    }

    override suspend fun upload(parent: String, name: String, bytes: ByteArray): String = writes.withLock {
        withContext(Dispatchers.IO) {
            val parentRel = node(parent).document
            delay(interval().coerceAtLeast(150).toLong())
            ensureVacant(parentRel, name)
            val rel = if (parentRel.isEmpty()) "/$name" else "$parentRel/$name"
            val mime = when {
                name.endsWith(".jpg", true) || name.endsWith(".jpeg", true) -> "image/jpeg"
                name.endsWith(".nfo", true) || name.endsWith(".xml", true) -> "application/xml"
                else -> "application/octet-stream"
            }
            val req = Request.Builder()
                .url(urlFor(rel, directory = false))
                .put(bytes.toRequestBody(mime.toMediaType()))
                .authenticated()
                .build()
            client.newCall(req).execute().use { resp -> checkStatus(resp.code, "PUT") }
            val id = nodes.known(drive, listOf(rel)).singleOrNull()?.id ?: UUID.randomUUID().toString()
            withContext(NonCancellable) { nodes.remap(DocumentNode(drive, id, parent, rel)) }
            id
        }
    }
}

internal enum class WebDavCheck { OK, INVALID_URL, UNAUTHORIZED, NETWORK, UNAVAILABLE }

internal suspend fun checkWebDav(
    url: String,
    username: String,
    password: String,
    client: OkHttpClient = http,
    allowInsecure: Boolean = false
): WebDavCheck {
    val parsed = runCatching { url.trim().trimEnd('/').toHttpUrl() }.getOrNull()
        ?: return WebDavCheck.INVALID_URL
    if (!parsed.isHttps && !allowInsecure) return WebDavCheck.INVALID_URL
    return withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url(if (parsed.encodedPath.endsWith("/")) parsed else parsed.newBuilder().addPathSegment("").build())
                .method("PROPFIND", """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/></d:prop></d:propfind>"""
                    .toRequestBody("application/xml; charset=utf-8".toMediaType()))
                .header("Depth", "0")
                .apply {
                    if (username.isNotEmpty() || password.isNotEmpty())
                        header("Authorization", Credentials.basic(username, password, Charsets.UTF_8))
                }
                .build()
            client.newCall(req).execute().use { resp ->
                when (resp.code) {
                    in 200..299 -> WebDavCheck.OK
                    401, 403 -> WebDavCheck.UNAUTHORIZED
                    else -> WebDavCheck.UNAVAILABLE
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            WebDavCheck.NETWORK
        } catch (_: Exception) {
            WebDavCheck.UNAVAILABLE
        }
    }
}
