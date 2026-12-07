import {MuHttpClient} from "@/api/MuCoreConnector.ts";
import {type MuPacket} from "@/api/mupacket/MuPacket.ts";
import {MuMsgPacket} from "@/custom/api/MuMsgPacket.ts";
import {type CreateMuServerPacket_MPDataDefinition, CreateMuServerPacket, UpdateMuServerPacket} from "@/custom/api/MuServerPacket.ts";
import {ref} from "vue";
import {MuPacketRegistry} from "@/api/mupacket/MuPacketFactory.ts";

/** 服务器状态码，与后端 ServerStatus 一一对应 */
export const ServerStatusCode = {
    CREATING: 0,
    STOPPED: 1,
    PREPARING: 2,
    RUNNING: 3,
    STOPPING: 4,
    RESTARTING: 5,
    IN_ERROR: 6,
    ERROR: 7,
    STARTING: 8,
} as const;

/**
 * 状态码 -> i18n key（muserver.status.*）。显示的时候用 t(statusKey(code)) 取词，
 * 前端不再各写一份中文，切换语言时状态列也跟着变。
 */
const STATUS_KEY: Record<number, string> = {
    0: "muserver.status.creating",
    1: "muserver.status.stopped",
    2: "muserver.status.preparing",
    3: "muserver.status.running",
    4: "muserver.status.stopping",
    5: "muserver.status.restarting",
    6: "muserver.status.retrying",
    7: "muserver.status.error",
    8: "muserver.status.starting",
};

const STATUS_COLOR: Record<number, string> = {
    0: "text-muted-foreground",
    1: "text-muted-foreground",
    2: "text-amber-600",
    3: "text-emerald-600",
    4: "text-amber-600",
    5: "text-amber-600",
    6: "text-orange-600",
    7: "text-red-600",
    8: "text-amber-600",
};

export const statusKey = (code?: number): string =>
    code === undefined ? "" : (STATUS_KEY[code] ?? "");

export const statusColor = (code?: number): string =>
    code === undefined ? "text-muted-foreground" : (STATUS_COLOR[code] ?? "text-muted-foreground");

/** 状态码 -> Badge variant：运行绿、停止灰、过渡蓝、出错红 */
export type MuStatusVariant = "success" | "secondary" | "info" | "destructive";

const STATUS_VARIANT: Record<number, MuStatusVariant> = {
    0: "info",
    1: "secondary",
    2: "info",
    3: "success",
    4: "info",
    5: "info",
    6: "destructive",
    7: "destructive",
    8: "info",
};

export const statusVariant = (code?: number): MuStatusVariant =>
    code === undefined ? "secondary" : (STATUS_VARIANT[code] ?? "secondary");

/**
 * mucore.muserver:list 的一项。
 *
 * 字段照 MuPacketAPI 文档：`{ msid, name, desc, version, type, env, port, status }`，
 * 后端由 `MCJEServerAdapter` 直接摊平输出，不再有 msi / mssc 这一层。
 */
export interface MuServer {
    msid: string
    name: string
    desc: string
    version: string
    type: string
    env: string
    port: number
    status: number
    /** 启动配置：详情页的设置表单要用 */
    minMemory?: number
    maxMemory?: number
    hasGui?: boolean
    jvmFlags?: string
    /** 异常退出后是否自动重开 */
    autoRestart?: boolean
    /** 自动重开的最长连续次数 */
    maxRestartAttempts?: number
}

/** availableType 返回的服务器类型条目 */
export interface MuServerType {
    ID: string
    NAME: string
    DESC: string
}

export const MuServerList = ref<MuServer[]>([]);

const dataOf = <T>(packet: unknown): T | undefined =>
    (packet as { MP_DATA?: T } | undefined)?.MP_DATA;

/** 拉取服务器列表；MP_DATA 直接是服务器数组 */
export const refreshMuServerList = () =>
    MuHttpClient.get<Object>("api/v1/server/list").then((r) => {
        const data = dataOf<MuServer[]>((r as unknown) as MuPacket);
        MuServerList.value = Array.isArray(data) ? data : [];
        return MuServerList.value;
    });

/**
 * 拉取可用的服务器类型。
 *
 * 这条接口回的是 `mucore.internal:msg`，类型表被塞在 `msg` 里当字符串，
 * 所以还要再 JSON.parse 一次。
 */
export const fetchMuServerTypes = (): Promise<MuServerType[]> =>
    MuHttpClient.get<MuMsgPacket>("api/v1/server/availableType").then((r) => {
        const msg = dataOf<{ type?: string; msg?: string }>(r);
        if (!msg || (msg.type !== "OK" && msg.type !== "INFO") || !msg.msg) return [] as MuServerType[];
        try {
            const parsed = JSON.parse(msg.msg);
            if (!Array.isArray(parsed)) return [] as MuServerType[];
            // 字段名两边都兜：后端的 serializer 给的是 ID/NAME/DESC，反射出来的可能是小写
            return (parsed as Array<Record<string, unknown>>)
                .map((item) => ({
                    ID: String(item.ID ?? item.id ?? ""),
                    NAME: String(item.NAME ?? item.name ?? ""),
                    DESC: String(item.DESC ?? item.desc ?? ""),
                }))
                .filter((item) => item.ID !== "" && item.ID !== "unknown");
        } catch {
            return [] as MuServerType[];
        }
    });

/**
 * 某个核心类型当前可用的 Minecraft 版本。
 *
 * 回包和 availableType 一样是 `mucore.internal:msg`，版本表被 JSON 塞在 `msg` 里；
 * 上游取不到时后端回的是 WARN/ERR，这里统一给空数组，前端按「没有可用版本」处理。
 */
export const fetchMuServerVersions = (type: string): Promise<string[]> =>
    MuHttpClient.get<MuMsgPacket>(`api/v1/server/availableVersion/${encodeURIComponent(type)}`)
        .then((r) => {
            const msg = dataOf<{ type?: string; msg?: string }>(r)
            if (!msg || (msg.type !== "OK" && msg.type !== "INFO") || !msg.msg) return [] as string[]
            try {
                const parsed = JSON.parse(msg.msg)
                return Array.isArray(parsed) ? parsed as string[] : []
            } catch {
                return [] as string[]
            }
        })

/** 启动服务器 */
export const startMuServer = (msid: string) =>
    MuHttpClient.get<MuMsgPacket>(`api/v1/server/start/${encodeURIComponent(msid)}`)
        .finally(() => refreshMuServerList());

/** 停止服务器；enforce=true 走 forcestop（强制关闭） */
export const stopMuServer = (msid: string, enforce = false) =>
    MuHttpClient.get<MuPacket>(
        `api/v1/server/${enforce ? "forcestop" : "stop"}/${encodeURIComponent(msid)}`
    ).finally(() => refreshMuServerList());

/** 重启服务器：等旧进程退出再起新的，中间会经过 RESTARTING */
export const restartMuServer = (msid: string) =>
    MuHttpClient.get<MuMsgPacket>(`api/v1/server/restart/${encodeURIComponent(msid)}`)
        .finally(() => refreshMuServerList());

/** 删除服务器记录 */
export const deleteMuServer = (msid: string) =>
    MuHttpClient.get<MuMsgPacket>(`api/v1/server/delete/${encodeURIComponent(msid)}`)
        .finally(() => refreshMuServerList());

/** 创建进度：后端部署在后台跑，前端拿 msid 轮询 */
export interface MuCreateProgress {
    percent: number
    stage: string
    error?: string | null
}

export const fetchCreateProgress = (msid: string): Promise<MuCreateProgress | null> =>
    MuHttpClient.get<MuMsgPacket>(`api/v1/server/createProgress/${encodeURIComponent(msid)}`)
        .then((r) => {
            const msg = dataOf<{ type?: string; msg?: string }>(r)
            if (!msg || (msg.type !== "OK" && msg.type !== "INFO") || !msg.msg) return null
            try {
                return JSON.parse(msg.msg) as MuCreateProgress
            } catch {
                return null
            }
        })

/** 修改服务器设置（仅 STOPPED 时后端才接受） */
export const updateMuServer = (
    msid: string,
    data: {
        env: string
        MSSC: {
            minMemory: number; maxMemory: number; hasGui: boolean; jvmFlags: string; port: number
            autoRestart?: boolean; maxRestartAttempts?: number
        }
    },
): Promise<boolean> =>
    MuHttpClient.post<MuMsgPacket>("api/v1/server/update", UpdateMuServerPacket.create({
        msid,
        env: data.env,
        MSSC: data.MSSC,
    })).then((r) => dataOf<{ type?: string }>(r)?.type === "OK")
        .finally(() => refreshMuServerList())

/** 新建服务器；回包 type 为 OK 才算受理成功（真正的部署在后台继续） */
export const createMuServer = (data: CreateMuServerPacket_MPDataDefinition): Promise<boolean> =>
    MuHttpClient.post<MuMsgPacket>("api/v1/server/create", CreateMuServerPacket.create(data))
        .then((r) => dataOf<{ type?: string }>(r)?.type === "OK")
        .finally(() => refreshMuServerList());
