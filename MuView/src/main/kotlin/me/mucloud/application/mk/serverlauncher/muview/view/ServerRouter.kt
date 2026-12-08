package me.mucloud.application.mk.serverlauncher.muview.view

import com.google.gson.JsonObject
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.server.util.getValue
import me.mucloud.application.mk.serverlauncher.mupacket.api.ExecutableMuPacket
import me.mucloud.application.mk.serverlauncher.mupacket.api.MuPacketFactory
import me.mucloud.application.mk.serverlauncher.mupacket.mucore.internal.MuMsgOKPacket
import me.mucloud.application.mk.serverlauncher.muserver.MuServerService
import me.mucloud.application.mk.serverlauncher.muview.MuView

fun Application.initServerRoute() {
    routing {
        /**
         * 关闭 MuView。
         *
         * 只接受 POST:避免被链接预取、图片加载之类的方式误触发。
         * 准入由 [me.mucloud.application.mk.serverlauncher.muview.security.MuViewAccessGuard] 统一负责,
         * 这里不再单独判断来源地址或令牌。
         *
         * @since VoidLand V0 | DEV.1
         * @author Mu_Mu
         */
        post("muclose") {
            call.respond(MuMsgOKPacket("MuView is shutting down."))
            MuView.stop()
        }
        route("api/v1/server") {
            get("availableType") {
                call.respond(MuServerService.getAvailableServerTypes())
            }
            get("availableVersion/{type}") {
                val type: String by call.parameters
                call.respond(MuServerService.getAvailableVersions(type))
            }
            get("createProgress/{msid}") {
                val msid: String by call.parameters
                call.respond(MuServerService.getCreateProgress(msid))
            }
            get("list") {
                call.respond(MuServerService.getServerList())
            }
            get("delete/{msid}") {
                val msid: String by call.parameters
                call.respond(MuServerService.deleteMuServer(msid))
            }
            get("cancel/{msid}") {
                val msid: String by call.parameters
                call.respond(MuServerService.cancelCreateMuServer(msid))
            }
            get("remove/{msid}") {
                val msid: String by call.parameters
                call.respond(MuServerService.removeMuServer(msid))
            }
            get("start/{msid}") {
                val msid: String by call.parameters
                call.respond(MuServerService.startMuServer(msid))
            }
            get("restart/{msid}") {
                val msid: String by call.parameters
                call.respond(MuServerService.restartMuServer(msid))
            }
            get("stop/{msid}") {
                val msid: String by call.parameters
                call.respond(MuServerService.stopMuServer(msid, false))
            }
            get("forcestop/{msid}"){
                val msid: String by call.parameters
                call.respond(MuServerService.stopMuServer(msid, true))
            }

            post("create") {
                val raw = call.receive<JsonObject>()
                val mp = MuPacketFactory.toPacket(raw)
                call.respond(if(mp is ExecutableMuPacket){ mp.execute() } else mp)
            }
            post("update") {
                val raw = call.receive<JsonObject>()
                val mp = MuPacketFactory.toPacket(raw)
                call.respond(if(mp is ExecutableMuPacket){ mp.execute() } else mp)
            }

            post("import") {
                val raw = call.receive<JsonObject>()
                val mp = MuPacketFactory.toPacket(raw)
                call.respond(if(mp is ExecutableMuPacket){ mp.execute() } else mp)
            }
        }
    }
}