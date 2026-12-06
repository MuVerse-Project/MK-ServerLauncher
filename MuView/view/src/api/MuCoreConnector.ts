import axios, {type AxiosInstance, type AxiosRequestConfig, type AxiosResponse} from "axios";
import "@/custom/api/MuMsgPacket.ts";
import {MuPacket, type MuPacketData} from "@/api/mupacket/MuPacket.ts";
import {MuPacketRegistry} from "@/api/mupacket/MuPacketFactory.ts";
import {clearAccessToken, getAccessToken} from "@/api/accessToken.ts";

const resolveWebSocketUrl = (api: string) => {
    if (/^wss?:\/\//i.test(api)) {
        return api
    }

    const protocol = window.location.protocol === "https:" ? "wss" : "ws"
    const path = api.startsWith("/") ? api : `/${api}`
    // 与页面同源,不写死主机与端口;浏览器 WebSocket 不能自定义请求头,令牌只能走查询参数
    const token = getAccessToken()
    const url = token
        ? `${path}${path.includes("?") ? "&" : "?"}token=${encodeURIComponent(token)}`
        : path
    return `${protocol}://${window.location.host}${url}`
}

interface MuPacketAxiosConfig extends AxiosRequestConfig{
    usingMuPacket?: boolean
}

/**
 * # MuView Frontend
 *
 * ## MuHTTPClient Base
 *
 * The Mu's Customized HttpClient with Dual-Message Mode (JSON & MuPacket) based on Axios
 *
 * **Attention: Please use MuHttpClient, do not using this**
 *
 * @see MuHttpClient
 */
class MuHTTPClientBase{
    private readonly base: AxiosInstance

    constructor() {
        this.base = axios.create({
            // 同源请求:页面从哪个地址打开,就打到哪个地址
            baseURL: window.location.origin,
            timeout: 30000,
            withCredentials: false,
            headers: { "Content-Type": "application/json", },
        })

        this.base.interceptors.request.use(
            (config) => {
                const muConfig = config as MuPacketAxiosConfig

                // 令牌只存在内存里,每个请求现取现带;没有就不带,由服务端回 401
                const token = getAccessToken()
                if (token) {
                    config.headers = config.headers ?? {}
                    config.headers.Authorization = `Bearer ${token}`
                }

                if (muConfig.usingMuPacket === true) {
                    if(config.data instanceof MuPacket){
                        config.data = config.data.toJSON()
                    }
                }

                return config
            },
            (err) => Promise.reject(err),
        )

        this.base.interceptors.response.use(
            (response) => {
                const muConfig = response.config as MuPacketAxiosConfig;

                if (muConfig.usingMuPacket === false) {
                    return response;
                }

                const data = response.data;

                if (this.isMuPacketData(data)) {
                    try {
                        const packet = MuPacketRegistry.parse(data);
                        response.data = packet;
                        // 可执行包在解析后就地执行：MuMsgPacket 靠这一步弹 toast。
                        // 以前只有零星几个调用方手动 execute()，别的入口就静默吞掉了。
                        if (MuPacketRegistry.isExecutable(packet)) {
                            void packet.execute();
                        }
                    } catch (e) {
                        console.warn(`[MuPacketAxios] 解析失败 (MP_ID=${data.MP_ID}):`, e);
                    }
                }

                return response;
            },
            (error) => {
                // 令牌失效(或改过令牌)时清掉内存里的那枚,让路由守卫把用户送回登录页
                if (error?.response?.status === 401) {
                    clearAccessToken()
                }
                return Promise.reject(error)
            }
        )
    }

    private isMuPacketData<T extends object>(data: unknown): data is MuPacketData<T> {
        return (
            data !== null &&
            typeof data === "object" &&
            "MP_ID" in data &&
            "MP_DATA" in data &&
            "CID" in data &&
            typeof (data as Record<string, unknown>).MP_ID === "string"
        );
    }

    private async request<T = unknown>(config: MuPacketAxiosConfig): Promise<T> {
        const res = await this.base.request<unknown>(config);
        return res.data as T;
    }

    public get<T = MuPacket>(api: string, config?: MuPacketAxiosConfig): Promise<T>{
        return this.request<T>({ ...config, method: 'GET', url: api })
    }

    public post<T = MuPacket>(api: string, mp: MuPacket, config?: MuPacketAxiosConfig): Promise<T>{
        return this.request<T>({ ...config, method: 'POST', url: api, data: mp.toJSON() })
    }

    public getRaw<T = object>(api: string, config?: MuPacketAxiosConfig): Promise<T> {
        return this.request<T>({ ...config, usingMuPacket: false, method: 'GET', url: api })
    }

    public postRaw<T = object>(api: string, data?: unknown, config?: MuPacketAxiosConfig): Promise<T> {
        return this.request<T>({ ...config, usingMuPacket: false, method: 'POST', url: api, data: data })
    }
}

/**
 * # MuView Frontend
 *
 * ## Mu WebSocket Connection Base - MuWSConnectionBase
 *
 * ### Attention: Unstabled Base!
 *
 * The Mu's Customized WebSocket, receive String Message or MuPacket (Optional).
 *
 * **Attention: Please use MuWSConnection, do not using this**
 *
 * @see MuWSConnection
 */
class MuWSConnectionBase{
    private readonly base: WebSocket
    /**
     * 消息队列。
     *
     * 以前只留「最新一条」，调用方每 500~1000ms 取一次，日志那种连发的包会被直接盖掉——
     * 一条连接修好了，面板还是空的/漏的。现在改成队列，取一次消费一条，满了丢最旧的。
     */
    private readonly queue: (MuPacket | unknown)[] = []
    private static readonly QUEUE_LIMIT = 1000
    private finalError: unknown
    private usingMuPacket: boolean


    constructor(api: string, usingMuPacket: boolean = true) {
        this.usingMuPacket = usingMuPacket
        this.base = new WebSocket(resolveWebSocketUrl(api))
        this.base.onopen = (e) => {
            console.log("WebSocket Connected >> " + e)
        }
        this.base.onerror = (e) => {
            console.log("Websocket Occurred an Error! >> " + e.type.toString())
            this.base.close()
        }
        this.base.onmessage = (e) => {
            try {
                if(usingMuPacket){
                    const rawMsg = JSON.parse(e.data)
                    this.enqueue(this.isMuPacketData(rawMsg) ? MuPacketRegistry.parse(rawMsg) : rawMsg)
                }else{
                    this.enqueue(e.data)
                }
                this.finalError = undefined
            } catch (error) {
                this.finalError = error
                console.error(this.finalError)
                this.base.close(1003, "Closed Unexceptionally")
            }
        }
        this.base.onclose = (e) => {
            console.log("Websocket Closed! >> " + e.reason.toString())
        }
    }

    private isMuPacketData<T extends object>(data: unknown): data is MuPacketData<T> {
        return (
            data !== null &&
            typeof data === "object" &&
            "MP_ID" in data &&
            "MP_DATA" in data &&
            "CID" in data &&
            typeof (data as Record<string, unknown>).MP_ID === "string"
        );
    }

    /** 入队；超过上限就丢最旧的一条，避免长时间不取把内存吃掉 */
    private enqueue(msg: MuPacket | unknown) {
        this.queue.push(msg)
        if (this.queue.length > MuWSConnectionBase.QUEUE_LIMIT) {
            this.queue.splice(0, this.queue.length - MuWSConnectionBase.QUEUE_LIMIT)
        }
    }

    public getMsg(): MuPacket | unknown {
        if (this.finalError != null) {
            throw this.finalError
        }

        if(this.isConnected()){
            return this.queue.shift()
        }else{
            return undefined
        }
    }

    public isConnected(): boolean{
        return this.base.readyState == this.base.OPEN
    }

    public send(msg: any): unknown {
        if(this.base && this.isConnected()){
            if(this.usingMuPacket){
                const rawMsg = JSON.stringify(msg.toJSON())
                this.base.send(rawMsg)
                return this.getMsg()
            }else{
                this.base.send(msg)
                return this.getMsg()
            }
        }else{
            console.warn("Error occurred while send MSG to MuCore, probably MuCore OFFLINE")
        }
    }

    public close(){
        if(this.isConnected()){
            this.base.close()
        }
    }

    /**
     * 只发不取。
     *
     * [send] 里那句 `return this.getMsg()` 会顺手吃掉队列里一条待处理的包——
     * 命令输入这种「发完还要继续收日志」的场景不能用它，否则每发一条指令就丢一行日志。
     */
    public sendOnly(msg: any): boolean {
        if (!this.isConnected()) {
            console.warn("Error occurred while send MSG to MuCore, probably MuCore OFFLINE")
            return false
        }
        const raw = this.usingMuPacket && typeof msg?.toJSON === "function"
            ? JSON.stringify(msg.toJSON())
            : String(msg)
        this.base.send(raw)
        return true
    }
}

/**
 * # MuView Frontend
 *
 * ## MuHTTPClient
 *
 * The Mu's Customized HttpClient with Dual-Message Mode (JSON & MuPacket) based on Axios
 */
export const MuHttpClient = new MuHTTPClientBase()

/**
 * # MuView Frontend
 *
 * ## Mu WebSocket Connection - MuWSConnection
 *
 * ### Attention: Unstabled!
 *
 * The Mu's Customized WebSocket, receive String Message or MuPacket (Optional).
 */
export const MuWSConnection=
    (api: string, usingMuPacket: boolean = true)=> new MuWSConnectionBase(api, usingMuPacket)
