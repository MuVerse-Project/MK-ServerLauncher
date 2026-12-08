package me.mucloud.application.mk.serverlauncher.mupacket.muview

import com.google.gson.JsonObject
import kotlinx.serialization.json.Json
import me.mucloud.application.mk.serverlauncher.mucore.MuUtils.all
import me.mucloud.application.mk.serverlauncher.muenv.EnvPool
import me.mucloud.application.mk.serverlauncher.muenv.JavaEnvironment
import me.mucloud.application.mk.serverlauncher.muenv.MuEnvironmentService
import me.mucloud.application.mk.serverlauncher.mupacket.api.MuPacket2Core
import me.mucloud.application.mk.serverlauncher.mupacket.api.MuPacketInfo
import me.mucloud.application.mk.serverlauncher.muserver.MCJEServer
import me.mucloud.application.mk.serverlauncher.muserver.ServerPool
import java.io.File

val updateMuServerPacketInfo: MuPacketInfo<UpdateMuServerPacket> = object : MuPacketInfo<UpdateMuServerPacket>, MuPacket2Core {
    /** `muview.muserver:update` —— 前端改服务器设置（端口 / 内存 / JVM / GUI / 环境）。 */
    override val pid: String = "muview.muserver:update"

    override fun fromData(
        data: JsonObject,
        cid: Long
    ): UpdateMuServerPacket {
        require(all(data.has("msid"), data.has("env"), data.has("MSSC"))) { "Invalid update packet >> msid / env / MSSC is missing" }
        val msid = data["msid"].asString
        val envName = data["env"].asString
        val envResult = EnvPool.getEnv(envName)
        require(envResult.isOk) { "The MuEnvironment $envName is invalid" }

        val msscJson = data["MSSC"].asJsonObject
        val mssc = MCJEServer.StartupConfig(
            minMemory = msscInt(msscJson, "minMemory"),
            maxMemory = msscInt(msscJson, "maxMemory"),
            hasGui = msscJson.get("hasGui")?.takeIf { !it.isJsonNull }?.asBoolean ?: false,
            jvmFlag = msscJson.get("jvmFlags")?.takeIf { !it.isJsonNull }?.asString ?: "",
            port = msscInt(msscJson, "port"),
            autoRestart = msscJson.get("autoRestart")?.takeIf { !it.isJsonNull }?.asBoolean ?: true,
            maxRestartAttempts = msscJson.get("maxRestartAttempts")?.takeIf { !it.isJsonNull }?.asInt ?: 3,
        )
        return UpdateMuServerPacket(msid, mssc, envResult.value!!, cid)
    }
}

val sendMuServerCommandPacketInfo: MuPacketInfo<SendMuServerCommandPacket> = object : MuPacketInfo<SendMuServerCommandPacket>, MuPacket2Core {
    /** `muview.muserver:command` —— 前端往服务器控制台送一条指令。 */
    override val pid: String = "muview.muserver:command"

    override fun fromData(
        data: JsonObject,
        cid: Long
    ): SendMuServerCommandPacket {
        require(all(data.has("msid"), data.has("cmd"))) { "Invalid command packet >> msid / cmd is missing" }
        return SendMuServerCommandPacket(data["msid"].asString, data["cmd"].asString, cid)
    }
}

val createMuServerPacketInfo: MuPacketInfo<CreateMuServerPacket> = object: MuPacketInfo<CreateMuServerPacket>, MuPacket2Core{
    override val pid: String = "muview.muserver:create"

    override fun fromData(
        data: JsonObject,
        cid: Long
    ): CreateMuServerPacket {
        require(all(data.has("MSI"), data.has("MSSC"))) { "Invalid create packet >> MSI or MSSC is missing" }
        val msiJson = data["MSI"].asJsonObject
        val msscJson = data["MSSC"].asJsonObject

        // 缺字段时要报「缺的是哪一个」：前端某一项没选中（Select 的空值会变成 undefined，序列化时键直接消失），
        // 以前这里直接 msiJson["type"].asString，报的是 getAsString() 拿到 null，
        // 整条链路看不出是哪个字段丢了（2026-12-08 踩过，前后查了一个多小时）
        val typeId = msiStr(msiJson, "type")
        val typeResult = ServerPool.getType(typeId)
        require(typeResult.isOk) { "Unknown server type: $typeId" }

        val envName = msiStr(msiJson, "env")
        val envResult = EnvPool.getEnv(envName)
        require(envResult.isOk) { "The MuEnvironment $envName is invalid" }

        val mssc = MCJEServer.StartupConfig(
            minMemory = msscInt(msscJson, "minMemory"),
            maxMemory = msscInt(msscJson, "maxMemory"),
            hasGui = msscJson.get("hasGui")?.takeIf { !it.isJsonNull }?.asBoolean ?: false,
            jvmFlag = msscJson.get("jvmFlags")?.takeIf { !it.isJsonNull }?.asString ?: "",
            port = msscInt(msscJson, "port"),
            autoRestart = msscJson.get("autoRestart")?.takeIf { !it.isJsonNull }?.asBoolean ?: true,
            maxRestartAttempts = msscJson.get("maxRestartAttempts")?.takeIf { !it.isJsonNull }?.asInt ?: 3,
        )
        val msi = MCJEServer.Info(
            msid = msiJson.get("msid")?.takeIf { !it.isJsonNull && it.asString.isNotBlank() }?.asString
                ?: ServerPool.randomMSID(),
            name = msiStr(msiJson, "name"),
            version = msiStr(msiJson, "version"),
            type = typeResult.value!!,
            desc = msiJson.get("desc")?.takeIf { !it.isJsonNull }?.asString ?: "",
            env = envResult.value!!,
        )
        return CreateMuServerPacket(MCJEServer(msi, mssc), cid)
    }
}

/**
 * 取一个必填字符串，缺了就直接报字段名。
 *
 * 只认「键不存在」和「值是 null」两种缺失；空字符串放过去，由后面的业务校验兜
 * （版本号之类前端可能合法地留空，语义留给调用方判断）。
 */
private fun msiStr(obj: JsonObject, key: String): String {
    val el = obj.get(key) ?: throw IllegalArgumentException("Invalid create packet >> MSI.$key is missing")
    require(!el.isJsonNull) { "Invalid create packet >> MSI.$key is null" }
    return el.asString
}

/** 取一个必填整数，缺了直接报字段名 */
private fun msscInt(obj: JsonObject, key: String): Int {
    val el = obj.get(key) ?: throw IllegalArgumentException("Invalid create packet >> MSSC.$key is missing")
    require(!el.isJsonNull) { "Invalid create packet >> MSSC.$key is null" }
    return el.asInt
}

val importMuServerPacketInfo: MuPacketInfo<ImportMuServerPacket> = object: MuPacketInfo<ImportMuServerPacket>, MuPacket2Core{
    override val pid: String = "muview.muserver:import"

    override fun fromData(
        data: JsonObject,
        cid: Long
    ): ImportMuServerPacket {
        val valid = all(data.has("MSL"), data.has("EV_NAME"), data.has("MSSC"))
        if(valid){
            val msl = File(data["MSL"].asString)
            val ev = EnvPool.getEnv(data["EV_NAME"].asString)
                .let { if(!it.isOk) throw UnsupportedOperationException("The MuEnvironment ${data["EV_NAME"].asString} is invalid") else return@let it.value!! }
            val mssc = Json.decodeFromString<MCJEServer.StartupConfig>(data["MSSC"].asString)
            return ImportMuServerPacket(msl, ev, mssc, cid)
        }else{
            throw UnsupportedOperationException("Do not read MP_DATA from MuPacket")
        }
    }
}

val createMuEnvPacketInfo: MuPacketInfo<CreateMuEnvPacket> = object : MuPacketInfo<CreateMuEnvPacket>, MuPacket2Core {
    override val pid: String = "muview.muenv:create"

    override fun fromData(
        data: JsonObject,
        cid: Long
    ): CreateMuEnvPacket {
        val vaild = all(data.has("name"), data.has("path"))
        if(vaild){
            val name = data["name"].asString
            val path = data["path"].asString
            return CreateMuEnvPacket(name, path, cid)
        }else{
            throw UnsupportedOperationException("Do not read MP_DATA from MuPacket")
        }
    }
}