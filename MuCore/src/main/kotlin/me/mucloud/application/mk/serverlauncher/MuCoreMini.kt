package me.mucloud.application.mk.serverlauncher

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import me.mucloud.application.mk.serverlauncher.mucore.MuConfiguration
import me.mucloud.application.mk.serverlauncher.mucore.external.AppInfoStatus
import me.mucloud.application.mk.serverlauncher.mucore.external.SystemMonitor
import me.mucloud.application.mk.serverlauncher.mucore.external.MuLogger
import me.mucloud.application.mk.serverlauncher.muenv.EnvPool
import me.mucloud.application.mk.serverlauncher.muenv.JavaEnvironment
import me.mucloud.application.mk.serverlauncher.muenv.JavaEnvironmentAdapter
import me.mucloud.application.mk.serverlauncher.mupacket.api.MuPacket
import me.mucloud.application.mk.serverlauncher.mupacket.api.MuPacketAdapter
import me.mucloud.application.mk.serverlauncher.mupacket.api.MuPacketFactory
import me.mucloud.application.mk.serverlauncher.mupacket.mucore.internal.MuMsgPacketInfo
import me.mucloud.application.mk.serverlauncher.mupacket.mucore.muenv.muEnvInfoPacketInfo
import me.mucloud.application.mk.serverlauncher.mupacket.mucore.muenv.muEnvListPacketInfo
import me.mucloud.application.mk.serverlauncher.mupacket.mucore.muserver.muServerInfoPacketInfo
import me.mucloud.application.mk.serverlauncher.mupacket.mucore.muserver.muServerListPacketInfo
import me.mucloud.application.mk.serverlauncher.mupacket.mucore.muserver.muServerLogPacketInfo
import me.mucloud.application.mk.serverlauncher.mupacket.mucore.muserver.muServerStatusPacketInfo
import me.mucloud.application.mk.serverlauncher.mupacket.muview.createMuEnvPacketInfo
import me.mucloud.application.mk.serverlauncher.mupacket.muview.createMuServerPacketInfo
import me.mucloud.application.mk.serverlauncher.mupacket.muview.importMuServerPacketInfo
import me.mucloud.application.mk.serverlauncher.mupacket.muview.updateMuServerPacketInfo
import me.mucloud.application.mk.serverlauncher.mupacket.muview.sendMuServerCommandPacketInfo
import me.mucloud.application.mk.serverlauncher.muserver.MCJEServer
import me.mucloud.application.mk.serverlauncher.muserver.MCJEServerAdapter
import me.mucloud.application.mk.serverlauncher.muserver.MCJEServerType
import me.mucloud.application.mk.serverlauncher.muserver.MCJEServerTypeSerializer
import me.mucloud.application.mk.serverlauncher.muserver.ServerPool

object MuCoreMini {

    private val MuCoreInfo: AppInfoStatus = AppInfoStatus("MuCore DEV Beta", "VoidLand V0 Beta.1")
    private val MuCoreConfiguration: MuConfiguration = MuConfiguration()
    val gson: Gson = GsonBuilder()
        .setPrettyPrinting()
        .registerTypeAdapter(JavaEnvironment::class.java, JavaEnvironmentAdapter)
        .registerTypeAdapter(MCJEServer::class.java, MCJEServerAdapter)
        .registerTypeAdapter(MCJEServerType::class.java, MCJEServerTypeSerializer)
        .registerTypeHierarchyAdapter(MuPacket::class.java, MuPacketAdapter)
        .create()

    fun start() {
        regMuPackets()
        EnvPool.scanEnv()
        ServerPool.scanMuServer()
        SystemMonitor.initMonitor(MuCoreConfiguration.getSystemMonitorInterval())
    }

    /** 关闭只能跑一次：Ktor 的 ApplicationStopping 和 JVM 的 shutdown hook 都会调到这里 */
    private val stopped = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * 关闭。
     *
     * 顺序要紧：**先把服务器停干净再保存**，不然存下去的状态还是 RUNNING，
     * 下次起来会以为它们还在跑（2026-12-08 加的这一段）。
     *
     * 停服是阻塞的，但两个入口可能同时进来，所以用原子开关把它们串起来：
     * 第二次调用直接返回，免得对已经停掉的服务器再来一遍。
     */
    fun stop() {
        if (!stopped.compareAndSet(false, true)) return

        MuLogger.info("MuCore", "Shutting down, stopping running servers first...")
        runCatching { ServerPool.shutdownAll() }
            .onFailure { MuLogger.warn("MuCore", "shutdownAll failed: ${it.message}") }
        EnvPool.save()
        ServerPool.saveServers()
        SystemMonitor.close()
        MuLogger.info("MuCore", "Shutdown complete.")
    }

    fun getMuCoreInfo(): AppInfoStatus = MuCoreInfo
    fun getMuCoreConfig(): MuConfiguration = MuCoreConfiguration

    private fun regMuPackets(){
        MuPacketFactory.regMuPacket(MuMsgPacketInfo)
        MuPacketFactory.regMuPacket(muEnvInfoPacketInfo)
        MuPacketFactory.regMuPacket(muEnvListPacketInfo)
        MuPacketFactory.regMuPacket(muServerInfoPacketInfo)
        MuPacketFactory.regMuPacket(muServerListPacketInfo)
        MuPacketFactory.regMuPacket(muServerLogPacketInfo)
        MuPacketFactory.regMuPacket(muServerStatusPacketInfo)
        MuPacketFactory.regMuPacket(createMuServerPacketInfo)
        MuPacketFactory.regMuPacket(updateMuServerPacketInfo)
        MuPacketFactory.regMuPacket(sendMuServerCommandPacketInfo)
        MuPacketFactory.regMuPacket(importMuServerPacketInfo)
        MuPacketFactory.regMuPacket(createMuEnvPacketInfo)
    }

}