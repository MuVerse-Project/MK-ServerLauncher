import {MuPacket} from "@muapi/mupacket/MuPacket.ts";
import {MuPacketRegistry} from "@/api/mupacket/MuPacketFactory.ts";

/**
 * # MuPacket API For TypeScript | MuPacketAPI4TS
 *
 * ## MuView Packs - Create Environment MuPacket
 *
 * MP_ID: muview.muenv:create
 *
 * MP_DATA:
 * ```
 * {
 *     name: string
 *     path: string
 * }
 * ```
 */
interface CreateMuEnvPacket_MPDataDefinition{
    name: string
    path: string
}

export class CreateMuEnvPacket extends MuPacket<CreateMuEnvPacket_MPDataDefinition>{
    /** 这是 MuView 发往 MuCore 的包，方向与基类默认值相反。 */
    static readonly DIRECTION = "2core" as const;

    static create(data: CreateMuEnvPacket_MPDataDefinition){
        return new CreateMuEnvPacket({
            MP_ID: "muview.muenv:create",
            MP_DATA: data,
            CID: MuPacketRegistry.generateCID(),
        })
    }
}

MuPacketRegistry.register("muview.muenv:create", CreateMuEnvPacket)

/**
 * MuCore 推给 MuView 的环境列表。
 *
 * MP_ID: mucore.muenv:list，MP_DATA 是 MuEnv 数组。
 *
 * 以前前端只注册了 `muview.muenv:create`，后端这条回来的包没人认识，
 * 被当成 MuPacketError，MP_DATA 拿不到，环境列表就永远是空的——
 * 表现成新建服务器时「没有可用 Java 环境」、预设值全空（2026-12-08 查出来的）。
 */
export class MuEnvListPacket extends MuPacket<object> {}

MuPacketRegistry.register("mucore.muenv:list", MuEnvListPacket)
