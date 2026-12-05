package me.thenano.yamibo.yamibo_app.repository.download

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString

@Serializable
private data class LibraryCatalog(val version: Int, val libraryId: String, val members: List<DownloadTaskKey>,
                                  val localOnly: List<DownloadTaskKey> = emptyList())

internal data class LibraryMembership(val members: Set<DownloadTaskKey>, val localOnly: Set<DownloadTaskKey>)

@Serializable
private data class SignedCatalog(val catalog: LibraryCatalog, val mac: String)

/** The signed membership is the portable trust boundary. Payloads remain ordinary files. */
internal class DownloadLibraryManifest(private val owner: Int, bytes: ByteArray) {
    private val key = bytes.toByteString().also { require(it.size == 32) }
    private fun sign(message: String) = message.encodeUtf8().hmacSha256(key).hex()
    val id = sign("yamibo/library/id/v1")
    fun code(): String = "YM1-" + key.base64Url().trimEnd('=')

    private fun mac(catalog: LibraryCatalog) = sign("yamibo/library/catalog/v1\n$owner\n" + Json.encodeToString(catalog))

    fun encode(members: Set<DownloadTaskKey>, localOnly: Set<DownloadTaskKey> = emptySet()): String {
        require(members.containsAll(localOnly))
        val catalog = LibraryCatalog(1, id, members.sortedBy { it.stableId }, localOnly.sortedBy { it.stableId })
        return Json.encodeToString(SignedCatalog(catalog, mac(catalog)))
    }

    fun verify(text: String): LibraryMembership {
        val signed = Json.decodeFromString<SignedCatalog>(text)
        val expected = mac(signed.catalog)
        var diff = 0
        require(signed.mac.length == expected.length)
        for (i in expected.indices) diff = diff or (expected[i].code xor signed.mac[i].code)
        require(diff == 0 && signed.catalog.version == 1 && signed.catalog.libraryId == id) { "書庫驗證失敗，請確認登入帳號、資料夾與復原碼" }
        val members = signed.catalog.members.toSet()
        val local = signed.catalog.localOnly.toSet()
        require(members.size == signed.catalog.members.size && members.containsAll(local))
        return LibraryMembership(members, local)
    }

    companion object {
        fun recover(owner: Int, code: String): DownloadLibraryManifest {
            val value = code.trim()
            require(value.matches(Regex("YM1-[A-Za-z0-9_-]{43}"))) { "復原碼格式錯誤" }
            return DownloadLibraryManifest(owner, requireNotNull(value.drop(4).decodeBase64()).toByteArray())
                .also { require(it.code() == value) { "復原碼格式錯誤" } }
        }
    }
}
