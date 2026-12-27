package me.mucloud.application.mk.serverlauncher.muview

import com.google.gson.Gson
import io.ktor.http.*
import io.ktor.serialization.gson.*
import io.ktor.server.application.*
import io.ktor.server.engine.*
import io.ktor.server.http.content.*
import io.ktor.server.netty.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.sessions.*
import io.ktor.server.plugins.cors.routing.*
import io.ktor.server.routing.*
import io.ktor.server.sessions.*
import io.ktor.server.websocket.*
import me.mucloud.application.mk.serverlauncher.MuCoreMini
import me.mucloud.application.mk.serverlauncher.mucore.external.MuLogger
import me.mucloud.application.mk.serverlauncher.muenv.JavaEnvironment
import me.mucloud.application.mk.serverlauncher.muenv.JavaEnvironmentAdapter
import me.mucloud.application.mk.serverlauncher.mupacket.api.MuPacket
import me.mucloud.application.mk.serverlauncher.mupacket.api.MuPacketAdapter
import me.mucloud.application.mk.serverlauncher.muserver.MCJEServer
import me.mucloud.application.mk.serverlauncher.muserver.MCJEServerAdapter
import me.mucloud.application.mk.serverlauncher.muserver.MCJEServerType
import me.mucloud.application.mk.serverlauncher.muserver.MCJEServerTypeSerializer
import me.mucloud.application.mk.serverlauncher.muview.mulink.initWebSocket
import me.mucloud.application.mk.serverlauncher.muview.security.MuViewAccessGuard
import me.mucloud.application.mk.serverlauncher.muview.security.MuViewAuth
import me.mucloud.application.mk.serverlauncher.muview.security.MuViewSession
import me.mucloud.application.mk.serverlauncher.muview.security.initAuthRoute
import me.mucloud.application.mk.serverlauncher.muview.view.initEnvRoute
import me.mucloud.application.mk.serverlauncher.muview.view.initServerRoute
import org.slf4j.LoggerFactory
import kotlin.time.Duration.Companion.seconds

/** 网络层/跨域解析用的 logger（不挂在 MuView 的 application 日志上）。 */
private val muViewNetLogger = LoggerFactory.getLogger("MuView.Net")

/**
 * WebSocket 单帧上限:1 MB。
 *
 * 前端发来的控制包(操作指令、命令)最多几 KB,给个硬上限,
 * 免得一帧超大消息把解码与内存吃光。超过直接断开(见 [initWebSocket] 的收包循环)。
 */
const val MUVIEW_WS_MAX_FRAME_BYTES: Long = 1024L * 1024

val MuCore: MuCoreMini = MuCoreMini
lateinit var MuView: EmbeddedServer<NettyApplicationEngine, NettyApplicationEngine.Configuration>

val gson: Gson = MuCore.gson

var MuView_Port: Int = MuCore.getMuCoreConfig().getMuViewPort()
    private set

fun main() {
    MuCore.start()
    MuView = embeddedServer(
        module = Application::module,
        factory = Netty,
        environment = applicationEnvironment { log = LoggerFactory.getLogger("MuView") },
        configure = {
            // 监听地址由配置决定：默认 127.0.0.1，只有显式配成 0.0.0.0 才对外。
            connector {
                port = MuView_Port
                host = MuCore.getMuCoreConfig().getMuViewHost()
            }
        }
    )
    MuView.addShutdownHook(MuCore::stop)
    MuView.monitor.subscribe(ApplicationStopping) { MuCore.stop() }
    MuView.start(wait = true)
    MuLogger.info("iLoveMu!", "Starting MK-ServerLauncher | Ver.${MuCore.getMuCoreInfo().ver}")
}

fun Application.installPlugins(){
    install(CORS){
        // 默认不放行任何跨域：前端与 API 同源（含反向代理）时压根不会走 CORS，
        // 真需要跨域由用户在 MuViewCorsOrigins 里显式列出 origin，不写死 anyHost()。
        val origins = MuCore.getMuCoreConfig().getMuViewCorsOrigins()
        // 配置里写的是完整 origin（https://panel.example.com），allowHost 要的却是 host[:port]，
        // 所以逐条解析：只接受 http/https 的规范 origin，其余（*、通配子域、带路径/参数/片段）一概忽略并告警。
        // 这里 allowCredentials = true，放行范围必须收死，宁可少放不能多放。
        val allowed = origins.mapNotNull { parseCorsOrigin(it) }
        if (allowed.isNotEmpty()) {
            allowed.forEach { (protocol, hostWithPort) -> allowHost(hostWithPort, schemes = listOf(protocol)) }
            muViewNetLogger.info("[MuView] CORS 已放行来源: {}", allowed.joinToString { (p, h) -> "$p://$h" })
            allowMethod(HttpMethod.Get)
            allowMethod(HttpMethod.Post)
            allowMethod(HttpMethod.Put)
            allowMethod(HttpMethod.Delete)
            allowMethod(HttpMethod.Options)
            allowHeader("Content-Type")
            allowSameOrigin = false
            allowNonSimpleContentTypes = true
            allowCredentials = true
        }
    }
    install(ContentNegotiation){
        gson{
            setPrettyPrinting()
            registerTypeAdapter(JavaEnvironment::class.java, JavaEnvironmentAdapter)
            registerTypeAdapter(MCJEServer::class.java, MCJEServerAdapter)
            registerTypeAdapter(MCJEServerType::class.java, MCJEServerTypeSerializer)
            registerTypeHierarchyAdapter(MuPacket::class.java, MuPacketAdapter)
        }
    }
    install(WebSockets) {
        pingPeriod = 15.seconds
        timeout = 15.seconds
        // 以前是 Long.MAX_VALUE：一帧多大都收，内存与日志都能被一条消息打爆。
        // 收到超限帧时 Netty/Ktor 会按协议直接断开（1009 Message Too Big）；业务层再兜一道（见 initWebSocket）。
        maxFrameSize = MUVIEW_WS_MAX_FRAME_BYTES
        masking = false
        contentConverter = GsonWebsocketContentConverter(gson)
    }
    // 固定安全响应头：禁 MIME 嗅探、禁被 iframe 嵌入、不外带 Referer。
    // 不加 CSP —— 现有 SPA 的字体/脚本/内联样式会被严格策略误伤。
    install(createApplicationPlugin("MuViewSecurityHeaders") {
        onCall { call ->
            call.response.headers.append("X-Content-Type-Options", "nosniff")
            call.response.headers.append("X-Frame-Options", "DENY")
            call.response.headers.append("Referrer-Policy", "no-referrer")
        }
    })
    install(Sessions) {
        // 会话放在签名 Cookie 里:服务端不存状态,重启不掉登录;
        // 签名密钥由访问令牌派生,令牌一改,旧会话立即失效。
        // 先确保有可用令牌:配置为空时这里会生成一次性临时令牌(只在内存,WebUI 首次登录页可见)。
        MuViewAuth.ensureBootstrapToken()
        cookie<MuViewSession>(MuViewAuth.SESSION_NAME) {
            cookie.path = "/"
            cookie.httpOnly = true
            cookie.maxAge = MuViewAuth.SESSION_MAX_AGE_SECONDS.seconds
            cookie.extensions["SameSite"] = "Lax"
            transform(SessionTransportTransformerMessageAuthentication(MuViewAuth.signingKey))
        }
    }
}

/**
 * 解析一条 `MuViewCorsOrigins` 配置，返回 `(scheme, host[:port])`；不合法返回 null 并告警。
 *
 * 配置里写的是**完整 origin**（`https://panel.example.com`、`http://192.168.1.10:5173`），
 * 而 Ktor 的 `allowHost(host, schemes)` 要的是不含 scheme 的 `host[:port]`（它自己会断言 `://` 不在 host 里）。
 *
 * 规则（最保守的那一档）：
 * - 必须以 `http://` 或 `https://` 开头；
 * - host 不能为空、不能含 `*`（连 `*.example.com` 通配也一律拒绝并告警，要放多个子域就逐个写）；
 * - 不能带路径（`/` 除外）、查询参数、fragment、用户信息 —— origin 本身就不该有这些；
 * - 端口取默认值（http 80 / https 443）时不写端口，其余原样拼上。
 *
 * @since VoidLand V0 | DEV.2
 * @author Mu_Mu
 */
private fun parseCorsOrigin(raw: String): Pair<String, String>? {
    val text = raw.trim()
    if (text.isEmpty()) return null
    if ('*' in text) {
        muViewNetLogger.warn("[MuView] 忽略 CORS 来源 `{}`：不支持通配符（*），请逐个写出完整 origin", text)
        return null
    }
    val lower = text.lowercase()
    if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
        muViewNetLogger.warn("[MuView] 忽略 CORS 来源 `{}`：必须以 http:// 或 https:// 开头（写完整 origin）", text)
        return null
    }
    val url = runCatching { Url(text) }.getOrNull()
    if (url == null) {
        muViewNetLogger.warn("[MuView] 忽略 CORS 来源 `{}`：无法解析为 URL", text)
        return null
    }
    val protocol = url.protocol.name.lowercase()
    if (protocol != "http" && protocol != "https") {
        muViewNetLogger.warn("[MuView] 忽略 CORS 来源 `{}`：只支持 http / https", text)
        return null
    }
    val host = url.host.trim()
    if (host.isEmpty() || '*' in host) {
        muViewNetLogger.warn("[MuView] 忽略 CORS 来源 `{}`：host 为空或含通配符", text)
        return null
    }
    if (url.encodedPath.isNotEmpty() && url.encodedPath != "/") {
        muViewNetLogger.warn("[MuView] 忽略 CORS 来源 `{}`：只写 origin，不要带路径", text)
        return null
    }
    if (url.encodedQuery.isNotEmpty() || url.trailingQuery || url.encodedFragment.isNotEmpty()) {
        muViewNetLogger.warn("[MuView] 忽略 CORS 来源 `{}`：只写 origin，不要带 ? 或 #", text)
        return null
    }
    if (url.user != null || url.password != null) {
        muViewNetLogger.warn("[MuView] 忽略 CORS 来源 `{}`：origin 里不能带用户信息", text)
        return null
    }
    // IPv6 字面量要带方括号才是合法的 Host 写法
    val hostText = if (':' in host) "[${host.trim('[', ']')}]" else host
    val port = url.specifiedPort
    val withPort = if (port <= 0 || port == url.protocol.defaultPort) hostText else "$hostText:$port"
    return protocol to withPort
}

fun Application.initMuView(){
    routing {
        singlePageApplication {
            useResources = true
            filesPath = "muview"
            defaultPage = "index.html"
        }
    }
}

fun Application.module() {
    installPlugins()
    install(MuViewAccessGuard)
    initAuthRoute()
    initServerRoute()
    initEnvRoute()
    initWebSocket()
    initMuView()
}
