package me.mucloud.application.mk.serverlauncher.mucore.external

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import me.mucloud.application.mk.serverlauncher.mucore.external.MuLogger.info
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

object MuHTTPClient {

    private val instance = OkHttpClient()

    /**
     * 解析响应体。
     *
     * 以前这里是 `gson.toJsonTree(body.string())`：那会把整段 JSON 当成一个**字符串值**包进 JsonPrimitive，
     * 后面再 `.asJsonObject` / `.asJsonArray` 必然抛 "Not a JSON Object"，
     * 连 Paper 这种正常返回的接口也会被判成失败。必须用 JsonParser 真正解析一次。
     *
     * @since VoidLand V0 | DEV.2
     */
    private fun parse(body: String): JsonElement = JsonParser.parseString(body)

    /**
     * # | Utils
     *
     * ## Get Body Message by Specified URL
     *
     * @param url Request URL
     * @return A Request body as [JsonObject]
     */
    fun getJsonObject(url: String): JsonObject {
        val request = Request.Builder().url(url).build()
        instance.newCall(request).execute().use { i ->
            return parse(i.body.string()).asJsonObject
        }
    }

    fun getJsonObject(url: String, key: String): JsonObject = getJsonObject(url).getAsJsonObject(key)

    /**
     * # | Utils
     *
     * ## Get Body Message by Specified URL
     *
     * @param url Request URL
     * @return A Request body as [JsonArray]
     */
    fun getJsonArray(url: String): JsonArray {
        val request = Request.Builder().url(url).build()
        instance.newCall(request).execute().use { i ->
            return parse(i.body.string()).asJsonArray
        }
    }

    fun getJsonArray(url: String, key: String): JsonArray = getJsonObject(url).getAsJsonArray(key)

    /**
     * 下载文件，按 64 KB 回调进度。
     *
     * `onProgress(已下载字节, 总字节)`；总字节拿不到时（chunked 响应）传 -1。
     * 失败（非 2xx、连接中断）直接抛，调用方负责把半截文件删掉。
     *
     * @since VoidLand V0 | DEV.2
     */
    fun downloadFile(url: String, file: File, onProgress: (Long, Long) -> Unit = { _, _ -> }) {
        val request = Request.Builder().url(url).build()
        instance.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "HTTP ${response.code} when downloading $url" }
            val body = response.body
            val total = body.contentLength()
            file.parentFile?.mkdirs()
            body.byteStream().use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var downloaded = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        onProgress(downloaded, total)
                    }
                }
            }
            info("MuClient", "Downloaded $url to ${file.name}")
        }
    }
}
