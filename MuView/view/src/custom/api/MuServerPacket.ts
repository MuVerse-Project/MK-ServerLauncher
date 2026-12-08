import {MuPacket} from "@muapi/mupacket/MuPacket.ts";
import {MuPacketRegistry} from "@/api/mupacket/MuPacketFactory.ts";

/**
 * # MuPacket API For TypeScript | MuPacketAPI4TS
 *
 * ## MuView Packs - Create MuServer MuPacket
 *
 * MP_ID: muview.muserver:create
 *
 * MP_DATA:
 * ```
 * {
 *     MSI: {
 *         msid?: string
 *         name: string
 *         desc: string
 *         version: string
 *         type: string
 *         env: string
 *     }
 *     MSSC: {
 *         minMemory: number
 *         maxMemory: number
 *         hasGui: boolean
 *         jvmFlags: string
 *         port: number
 *     }
 * }
 * ```
 */
export interface CreateMuServerPacket_MSI {
    /** 服务器 ID；留空则由 MuCore 生成 */
    msid?: string
    name: string
    desc: string
    version: string
    /** 服务器类型 ID，例如 "paper" */
    type: string
    /** 环境名，对应 MuEnv 的 EV_NAME */
    env: string
}

export interface CreateMuServerPacket_MSSC {
    minMemory: number
    maxMemory: number
    hasGui: boolean
    jvmFlags: string
    port: number
    /** 异常退出后是否自动重开，默认 true */
    autoRestart?: boolean
    /** 自动重开的最长连续次数，默认 3 */
    maxRestartAttempts?: number
}

export interface CreateMuServerPacket_MPDataDefinition {
    MSI: CreateMuServerPacket_MSI
    MSSC: CreateMuServerPacket_MSSC
}

export class CreateMuServerPacket extends MuPacket<CreateMuServerPacket_MPDataDefinition> {
    /** 这是 MuView 发往 MuCore 的包，方向与基类默认值相反。 */
    static readonly DIRECTION = "2core" as const;

    static create(data: CreateMuServerPacket_MPDataDefinition) {
        return new CreateMuServerPacket({
            MP_ID: "muview.muserver:create",
            MP_DATA: data,
            CID: MuPacketRegistry.generateCID(),
        })
    }
}

MuPacketRegistry.register("muview.muserver:create", CreateMuServerPacket)

/** 修改服务器设置（端口 / 内存 / JVM / GUI / 环境）；后端只在 STOPPED 时接受 */
export interface UpdateMuServerPacket_MPDataDefinition {
    msid: string
    env: string
    MSSC: {
        minMemory: number
        maxMemory: number
        hasGui: boolean
        jvmFlags: string
        port: number
        autoRestart?: boolean
        maxRestartAttempts?: number
    }
}

export class UpdateMuServerPacket extends MuPacket<UpdateMuServerPacket_MPDataDefinition> {
    /** MuView 发往 MuCore，方向与基类默认值相反。 */
    static readonly DIRECTION = "2core" as const;

    static create(data: UpdateMuServerPacket_MPDataDefinition) {
        return new UpdateMuServerPacket({
            MP_ID: "muview.muserver:update",
            MP_DATA: data,
            CID: MuPacketRegistry.generateCID(),
        })
    }
}

MuPacketRegistry.register("muview.muserver:update", UpdateMuServerPacket)

/** 向服务器控制台发一条原样指令；只在 RUNNING / STOPPING 时后端放行 */
export interface SendMuServerCommandPacket_MPDataDefinition {
    msid: string
    cmd: string
}

export class SendMuServerCommandPacket extends MuPacket<SendMuServerCommandPacket_MPDataDefinition> {
    /** MuView 发往 MuCore，方向与基类默认值相反。 */
    static readonly DIRECTION = "2core" as const;

    static create(data: SendMuServerCommandPacket_MPDataDefinition) {
        return new SendMuServerCommandPacket({
            MP_ID: "muview.muserver:command",
            MP_DATA: data,
            CID: MuPacketRegistry.generateCID(),
        })
    }
}

MuPacketRegistry.register("muview.muserver:command", SendMuServerCommandPacket)

/**
 * # 后端推给 MuView 的服务器包
 *
 * MP_ID 与 Kotlin 侧 `MuCoreMuServerPacketInfo` 对齐：`mucore.muserver:{list|info|status|console.log}`。
 * 以前只注册了 `muview.muserver:create`，列表接口回来就成了「未注册的 MP_ID」，
 * 响应被解析成 MuPacketError，前端永远拿到空列表。
 */
export class MuServerListPacket extends MuPacket<object> {}

export class MuServerInfoPacket extends MuPacket<object> {}

/** MP_DATA 是状态码数字 */
export class MuServerStatusPacket extends MuPacket<object> {}

/** MP_DATA 是 `{MS_ID, MS_OP: {lvl, msg}}` */
export class MuServerLogPacket extends MuPacket<object> {}

MuPacketRegistry.register("mucore.muserver:list", MuServerListPacket)
MuPacketRegistry.register("mucore.muserver:info", MuServerInfoPacket)
MuPacketRegistry.register("mucore.muserver:status", MuServerStatusPacket)
MuPacketRegistry.register("mucore.muserver:console.log", MuServerLogPacket)
