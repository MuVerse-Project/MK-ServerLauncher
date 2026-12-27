package me.mucloud.application.mk.serverlauncher.muview.mulink

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.server.websocket.*
import io.ktor.websocket.*
import com.google.gson.JsonParser
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.launch
import me.mucloud.application.mk.serverlauncher.mucore.external.SystemMonitor
import me.mucloud.application.mk.serverlauncher.mupacket.api.ExecutableMuPacket
import me.mucloud.application.mk.serverlauncher.mupacket.api.MuPacketFactory
import me.mucloud.application.mk.serverlauncher.muserver.ServerPool
import me.mucloud.application.mk.serverlauncher.muview.MUVIEW_WS_MAX_FRAME_BYTES
import me.mucloud.application.mk.serverlauncher.muview.gson

fun Application.initWebSocket() {
    routing {
        // WebSocket >> Fetch System Status & AppInfo Pack & Server Status Info Flow
        webSocket("api/v1/overview") {
            log.info("Connection [System Monitor] -> [Status: CONNECTED]")
            SystemMonitor.getStatus().collect { s ->
                sendSerialized(s)
            }
        }

        // WebSocket >> Fetch Servers Info Flow
        webSocket("api/v1/server/{msid}") {
            val server = call.parameters["msid"]
            if (server.isNullOrBlank()) {
                call.respond(HttpStatusCode.BadRequest, "Server Not Found.")
                return@webSocket
            }
            val callback = ServerPool.getMuServer(server)
            if (!callback.isOk) {
                call.respond(HttpStatusCode.BadRequest, "Server Not Found.")
                return@webSocket
            }

            val serverInst = callback.value!!

            // 0) 先把最近的日志补一遍：前端离开详情页时连接断开，这段时间没人订阅 msec，日志直接丢了。
            //    先补历史再订阅，顺序才对；反过来旧日志会排到新日志后面。
            serverInst.logBacklogSnapshot().forEach { sendSerialized(it) }

            // 1) 服务端事件（状态 / 日志）由子协程推给前端
            val pusher = launch {
                serverInst.msec.collect { sendSerialized(it) }
            }

            // 2) 客户端发来的包：**必须在这个块自己的协程里前台收**。
            //    Ktor 的 webSocket {} 块一旦返回就会关掉连接——以前两条流都 launch 出去、
            //    块立刻结束，结果握手 101 之后马上被 close，前端一帧也收不到（日志面板全空）。
            try {
                for (raw in incoming) {
                    if (raw !is Frame.Text) continue
                    // 兜底：帧上限已经在 WebSockets 插件里设了，这里再看一次原始字节数，
                    // 超限直接断开，不把超大 payload 交给 JSON 解析（不让它吃内存、也不往日志里刷）。
                    if (raw.data.size > MUVIEW_WS_MAX_FRAME_BYTES) {
                        log.warn(
                            "WebSocket [Server] frame too large ({} bytes > {}), closing",
                            raw.data.size,
                            MUVIEW_WS_MAX_FRAME_BYTES,
                        )
                        close(CloseReason(CloseReason.Codes.TOO_BIG, "Frame too large"))
                        break
                    }
                    val parsed = runCatching {
                        // 直接把帧里的文本当 JSON 解析。
                        // 以前是 gson.toJsonTree(raw.readText())：readText() 给的是 String，
                        // toJsonTree 会把它包成一个字符串值，再 asJsonObject 就抛 "Not a JSON Object"，
                        // 前端发来的包一个都进不来。
                        MuPacketFactory.toPacket(JsonParser.parseString(raw.readText()).asJsonObject)
                    }.getOrElse { e ->
                        log.warn("WebSocket [Server] cannot parse client packet: ${e.message}")
                        continue
                    }
                    if (parsed is ExecutableMuPacket) {
                        sendSerialized(parsed.execute())
                    }
                }
            } finally {
                pusher.cancel()
            }
        }
    }
}