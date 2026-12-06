package me.mucloud.application.mk.serverlauncher.mupacket.muview

import com.google.gson.JsonObject
import me.mucloud.application.mk.serverlauncher.muenv.JavaEnvironment
import me.mucloud.application.mk.serverlauncher.mupacket.api.AbstractMuPacket
import me.mucloud.application.mk.serverlauncher.mupacket.api.ExecutableMuPacket
import me.mucloud.application.mk.serverlauncher.mupacket.api.MuPacket
import me.mucloud.application.mk.serverlauncher.mupacket.api.MuPacket2Core
import me.mucloud.application.mk.serverlauncher.mupacket.api.MuPacketFactory.nextCallId
import me.mucloud.application.mk.serverlauncher.muserver.MCJEServer
import me.mucloud.application.mk.serverlauncher.muserver.MuServerService
import kotlin.random.Random

/**
 * 修改服务器设置（端口 / 内存 / JVM 参数 / GUI / Java 环境）。
 *
 * MP_ID: muview.muserver:update
 *
 * MP_DATA:
 * ```
 * {
 *     msid: string
 *     env: string
 *     MSSC: { minMemory, maxMemory, hasGui, jvmFlags, port, autoRestart, maxRestartAttempts }
 * }
 * ```
 *
 * 只在服务器处于 STOPPED 时生效，运行中会被服务层拒绝。
 *
 * @since VoidLand V0 | DEV.2
 * @author Mu_Mu
 */
class UpdateMuServerPacket(
    val msid: String,
    val mssc: MCJEServer.StartupConfig,
    val env: JavaEnvironment,
    cid: Long = Random.nextCallId(),
): AbstractMuPacket(updateMuServerPacketInfo, cid), ExecutableMuPacket, MuPacket2Core {

    override fun getData(): JsonObject = JsonObject().apply {
        addProperty("msid", msid)
        addProperty("env", env.name)
        add("MSSC", JsonObject().apply {
            addProperty("minMemory", mssc.minMemory)
            addProperty("maxMemory", mssc.maxMemory)
            addProperty("hasGui", mssc.hasGui)
            addProperty("jvmFlags", mssc.jvmFlag)
            addProperty("port", mssc.port)
            addProperty("autoRestart", mssc.autoRestart)
            addProperty("maxRestartAttempts", mssc.maxRestartAttempts)
        })
    }

    override fun execute(): MuPacket = MuServerService.updateMuServer(msid, mssc, env, getCallId())
}
