package me.mucloud.application.mk.serverlauncher.mupacket.muview

import com.google.gson.JsonObject
import me.mucloud.application.mk.serverlauncher.mupacket.api.AbstractMuPacket
import me.mucloud.application.mk.serverlauncher.mupacket.api.MuPacket2Core
import me.mucloud.application.mk.serverlauncher.mupacket.api.ExecutableMuPacket
import me.mucloud.application.mk.serverlauncher.mupacket.api.MuPacket
import me.mucloud.application.mk.serverlauncher.mupacket.api.MuPacketFactory.nextCallId
import me.mucloud.application.mk.serverlauncher.muserver.MCJEServer
import me.mucloud.application.mk.serverlauncher.muserver.MuServerService
import kotlin.random.Random

class CreateMuServerPacket(
    val ms: MCJEServer,
    cid: Long = Random.nextCallId(),
): AbstractMuPacket(createMuServerPacketInfo, cid), ExecutableMuPacket, MuPacket2Core {
    override fun getData(): JsonObject = JsonObject().apply {
        add("MSI", JsonObject().apply {
            addProperty("msid", ms.msi.msid)
            addProperty("name", ms.msi.name)
            addProperty("desc", ms.msi.desc)
            addProperty("version", ms.msi.version)
            addProperty("type", ms.msi.type.id)
            addProperty("env", ms.msi.env.name)
        })
        add("MSSC", JsonObject().apply {
            addProperty("minMemory", ms.mssc.minMemory)
            addProperty("maxMemory", ms.mssc.maxMemory)
            addProperty("hasGui", ms.mssc.hasGui)
            addProperty("jvmFlags", ms.mssc.jvmFlag)
            addProperty("port", ms.mssc.port)
            addProperty("autoRestart", ms.mssc.autoRestart)
            addProperty("maxRestartAttempts", ms.mssc.maxRestartAttempts)
        })
    }

    override fun execute(): MuPacket = MuServerService.createMuServer(ms, getCallId())
}