package me.mucloud.application.mk.serverlauncher.mupacket.mucore.muserver

import com.google.gson.JsonElement
import com.google.gson.JsonPrimitive
import me.mucloud.application.mk.serverlauncher.mupacket.api.MuPacketFactory.nextCallId
import me.mucloud.application.mk.serverlauncher.muserver.MCJEServer
import me.mucloud.application.mk.serverlauncher.muserver.ServerStatus
import kotlin.random.Random

class MuServerStatusPacket(
    targetServer: MCJEServer,
    val newStatus: ServerStatus,
    cid: Long = Random.nextCallId(),
): MuServerPacket(muServerStatusPacketInfo, targetServer, cid) {
    override fun getMSPData(): JsonElement = JsonPrimitive(newStatus.code)
}