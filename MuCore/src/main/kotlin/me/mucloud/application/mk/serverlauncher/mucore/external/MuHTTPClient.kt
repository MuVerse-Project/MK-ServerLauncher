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
     * File Downloader
     *
     * @since VoidLand V0 | DEV.1
     */
    fun downloadFile(url: String, file: File) {
        val request = Request.Builder().url(url).build()
        instance.newCall(request).execute().use { i ->
            i.body.byteStream().use { s ->
                if (!file.exists()) { file.createNewFile() }
                check(file.isFile) { "Target $file is not a file" }
                info("MuClient", "Downloading $url to ${file.name}")
                file.outputStream().use(s::copyTo)
                info("MuClient", "Downloaded $url to ${file.name}")
            }
        }
    }
}
