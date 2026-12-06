package me.mucloud.application.mk.serverlauncher.muserver

import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonSerializationContext
import com.google.gson.JsonSerializer
import me.mucloud.application.mk.serverlauncher.muenv.EnvPool
import java.lang.reflect.Type

/**
 * MCJEServer 的扁平表示。
 *
 * 一份结构同时给两处用：
 * 1. `servers/<name>/MK-ServerLauncher.json` 落盘（[MCJEServer.save]）
 * 2. 前端服务器列表（`MuServerPacket` 的字段与 `mucore.muserver:list` 对齐）
 *
 * 以前只有 `JsonSerializer`，`ServerPool.scanMuServer` 里的 `gson.fromJson` 反序列化不了，
 * 重启之后列表就是空的。补齐 `JsonDeserializer`，type / env 靠池子里的注册表反查。
 *
 * @since VoidLand V0 | DEV.2
 */
object MCJEServerAdapter : JsonSerializer<MCJEServer>, JsonDeserializer<MCJEServer> {

    override fun serialize(s: MCJEServer, t: Type, c: JsonSerializationContext): JsonElement =
        JsonObject().apply {
            val targetMSI = s.msi
            val targetMSS = s.mss

            addProperty("msid", targetMSI.msid)
            addProperty("name", targetMSI.name)
            addProperty("desc", targetMSI.desc)
            addProperty("version", targetMSI.version)
            addProperty("type", targetMSI.type.id)
            addProperty("env", targetMSI.env.name)
            addProperty("port", s.mssc.port)
            addProperty("status", targetMSS.code)

            // 启动配置也要落盘，否则读回来内存、GUI、JVM 参数全丢
            addProperty("minMemory", s.mssc.minMemory)
            addProperty("maxMemory", s.mssc.maxMemory)
            addProperty("hasGui", s.mssc.hasGui)
            addProperty("jvmFlags", s.mssc.jvmFlag)
            addProperty("autoRestart", s.mssc.autoRestart)
            addProperty("maxRestartAttempts", s.mssc.maxRestartAttempts)
        }

    override fun deserialize(json: JsonElement, t: Type, c: JsonDeserializationContext): MCJEServer {
        val raw = json.asJsonObject

        val typeId = raw.get("type")?.asString
            ?: throw JsonParseException("MCJEServer: missing field type")
        val type = ServerPool.getType(typeId)
        if (!type.isOk) throw JsonParseException("MCJEServer: unknown server type $typeId")

        val envName = raw.get("env")?.asString ?: ""
        val env = EnvPool.getEnv(envName)
        if (!env.isOk) throw JsonParseException("MCJEServer: unknown environment $envName")

        val msi = MCJEServer.Info(
            msid = raw.get("msid")?.asString ?: ServerPool.randomMSID(),
            name = raw.get("name")?.asString ?: throw JsonParseException("MCJEServer: missing field name"),
            version = raw.get("version")?.asString ?: "",
            type = type.value!!,
            desc = raw.get("desc")?.asString ?: "",
            env = env.value!!,
        )

        val mssc = MCJEServer.StartupConfig(
            minMemory = raw.get("minMemory")?.asInt ?: 1024,
            maxMemory = raw.get("maxMemory")?.asInt ?: 2048,
            hasGui = raw.get("hasGui")?.asBoolean ?: false,
            jvmFlag = raw.get("jvmFlags")?.asString ?: "",
            port = raw.get("port")?.asInt ?: 25565,
            autoRestart = raw.get("autoRestart")?.asBoolean ?: true,
            maxRestartAttempts = raw.get("maxRestartAttempts")?.asInt ?: 3,
        )

        return MCJEServer(msi, mssc).also { it.resetToStopped() }
    }
}
