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
