package me.mucloud.application.mk.serverlauncher.mupacket.muview

import com.google.gson.JsonObject
import me.mucloud.application.mk.serverlauncher.mupacket.api.AbstractMuPacket
import me.mucloud.application.mk.serverlauncher.mupacket.api.ExecutableMuPacket
import me.mucloud.application.mk.serverlauncher.mupacket.api.MuPacket
import me.mucloud.application.mk.serverlauncher.mupacket.api.MuPacket2Core
import me.mucloud.application.mk.serverlauncher.mupacket.api.MuPacketFactory.nextCallId
import me.mucloud.application.mk.serverlauncher.muserver.MuServerService
import kotlin.random.Random

/**
 * 向服务器控制台发一条指令。
 *
 * MP_ID: muview.muserver:command
 *
 * MP_DATA:
 * ```
 * {
 *     msid: string
 *     cmd: string
 * }
 * ```
 *
 * 只是把这一行原样送进服务端 stdin，不替前端加 `/`、也不改写内容；
 * 服务器不在运行（或已在停止中）时由服务层回 WARN，不会静默丢掉。
 *
 * @since VoidLand V0 | DEV.4
 * @author Mu_Mu
 */
class SendMuServerCommandPacket(
    val msid: String,
    val cmd: String,
    cid: Long = Random.nextCallId(),
): AbstractMuPacket(sendMuServerCommandPacketInfo, cid), ExecutableMuPacket, MuPacket2Core {

    override fun getData(): JsonObject = JsonObject().apply {
        addProperty("msid", msid)
        addProperty("cmd", cmd)
    }

    override fun execute(): MuPacket = MuServerService.sendCommand(msid, cmd, getCallId())
}
