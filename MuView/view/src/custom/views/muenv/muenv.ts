import {MuHttpClient} from "@/api/MuCoreConnector.ts";
import {type MuPacket} from "@/api/mupacket/MuPacket.ts";
import {CreateMuEnvPacket} from "@/custom/api/MuEnvPacket.ts";
import {MuMsgPacket} from "@/custom/api/MuMsgPacket.ts";
import {ref} from "vue";
import {defineStore} from "pinia";

export interface MuEnv{
    EV_NAME: string,
    EV_VER: string,
    EV_CODE: number,
    EV_LOC: string,
}

/**
 * 拉环境列表。
 *
 * 以前不管回来的是什么，直接把 MP_DATA 塞进 MuEnvList：包没注册时 MP_DATA 是 undefined，
 * 列表就变成 undefined，`envs.value.length` 会炸或者当 0 用（2026-12-08 踩过）。
 * 现在只在拿到数组时才覆盖，失败保留上一次的列表。
 */
export const refreshMuEnvList = () =>
    MuHttpClient.get<Object>("api/v1/env/list").then(r => {
        const data = (r as MuPacket)?.MP_DATA
        if (Array.isArray(data)) {
            MuEnvList.value = data as MuEnv[]
        }
        return MuEnvList.value
    })

export const addMuEnv = (mp: CreateMuEnvPacket) => {
    return MuHttpClient.post<MuMsgPacket>("api/v1/env/create", mp)
        .then<boolean>(r => r.MP_DATA.type === 'OK')
        .finally(() => refreshMuEnvList())
}

export const delMuEnv = (name: string) => {
    return MuHttpClient.get<MuMsgPacket>(`api/v1/env/delete/${name}`)
        .finally(() => refreshMuEnvList())
}

export const MuEnvList = ref<MuEnv[]>([])

export const useEnvImporterKey = defineStore('envImporterKey', () => {
    let EnvImporterKey = ref(0)
    const refreshKey = () => {
        EnvImporterKey.value++
    }
    return {EnvImporterKey, refreshKey}
})