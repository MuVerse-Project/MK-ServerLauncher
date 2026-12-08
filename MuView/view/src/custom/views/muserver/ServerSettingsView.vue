<script setup lang="ts">
import {computed, onMounted, ref, watch} from "vue";
import {useRoute, useRouter} from "vue-router";
import {useI18n} from "vue-i18n";
import {Button} from "@shadcn/button";
import {Input} from "@shadcn/input";
import {Checkbox} from "@shadcn/checkbox";
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue
} from "@shadcn/select";
import {toast} from "vue-sonner";
import {
  MuServerList,
  refreshMuServerList,
  ServerStatusCode,
  statusColor,
  statusKey,
  updateMuServer,
} from "@view/muserver/server.ts";
import {MuEnvList, refreshMuEnvList} from "@view/muenv/muenv.ts";

/**
 * 服务器设置页。
 *
 * 原来是嵌在详情页中间的一段表单，日志一长就得往下滚很久才能看着服务器状态。
 * 挪成独立路由 `/server/:msid/settings`，从详情页的按钮进来，改完回详情页。
 *
 * @since VoidLand V0 | DEV.3
 */
const {t} = useI18n()
const route = useRoute();
const router = useRouter();
const msid = String(route.params.msid || "");

const server = computed(() => MuServerList.value.find((s) => s.msid === msid));
const envs = computed(() => MuEnvList.value)
const canEdit = computed(() => server.value?.status === ServerStatusCode.STOPPED)
const saving = ref(false)
const settingsError = ref("")

const settings = ref({
  port: 25565,
  minMemory: 1024,
  maxMemory: 2048,
  hasGui: false,
  jvmFlags: "",
  env: "",
  autoRestart: true,
  maxRestartAttempts: 3,
})

const syncSettings = () => {
  const s = server.value
  if (!s) return
  settings.value = {
    port: s.port ?? 25565,
    minMemory: s.minMemory ?? 1024,
    maxMemory: s.maxMemory ?? 2048,
    hasGui: s.hasGui ?? false,
    jvmFlags: s.jvmFlags ?? "",
    env: s.env ?? "",
    autoRestart: s.autoRestart ?? true,
    maxRestartAttempts: s.maxRestartAttempts ?? 3,
  }
}

const goBack = () => router.push(`/server/${encodeURIComponent(msid)}`);

const saveSettings = async () => {
  const s = server.value
  if (!s || !canEdit.value || saving.value) return
  settingsError.value = ""

  const f = settings.value
  if (!Number.isInteger(f.port) || f.port < 1 || f.port > 65535) {
    settingsError.value = t("muserver.detail.portRange")
    return
  }
  if (f.minMemory <= 0 || f.maxMemory <= 0) {
    settingsError.value = t("muserver.detail.memoryOrder")
    return
  }
  if (f.minMemory > f.maxMemory) {
    settingsError.value = t("muserver.detail.memoryOrder")
    return
  }
  if (!Number.isInteger(f.maxRestartAttempts) || f.maxRestartAttempts < 0) {
    settingsError.value = t("muserver.detail.restartAttemptsRange")
    return
  }

  saving.value = true
  try {
    const ok = await updateMuServer(s.msid, {
      env: f.env,
      MSSC: {
        minMemory: f.minMemory,
        maxMemory: f.maxMemory,
        hasGui: f.hasGui,
        jvmFlags: f.jvmFlags.trim(),
        port: f.port,
        autoRestart: f.autoRestart,
        maxRestartAttempts: f.maxRestartAttempts,
      },
    })
    if (ok) {
      toast.success(t("muserver.detail.saved"))
      await refreshMuServerList()
      await syncSettings()
    } else {
      settingsError.value = t("muserver.detail.saveFailed")
    }
  } finally {
    saving.value = false
  }
}

onMounted(async () => {
  await refreshMuServerList();
  await refreshMuEnvList();
})

// 列表到货/切换服务器后同步一次表单
watch(server, syncSettings, {immediate: true})
</script>

<template>
  <div class="flex flex-col gap-5 w-full">
    <div class="flex items-center gap-3 flex-wrap">
      <Button variant="ghost" size="sm" @click="goBack">{{ t("muserver.detail.back") }}</Button>
      <blockquote class="border-l-2 border-black dark:border-white pl-3 font-bold">
        {{ server?.name || msid }} · {{ t("muserver.detail.settings") }}
      </blockquote>
      <span v-if="server" :class="['font-medium', statusColor(server.status)]">
        {{ statusKey(server.status) ? t(statusKey(server.status)) : "-" }}
      </span>
      <div class="ml-auto flex gap-2">
        <Button size="sm" :disabled="!canEdit || saving" @click="saveSettings">
          {{ t("muserver.detail.save") }}
        </Button>
      </div>
    </div>

    <span v-if="!canEdit" class="text-xs text-amber-600">{{ t("muserver.detail.settingsHint") }}</span>

    <div class="grid grid-cols-2 md:grid-cols-3 gap-3 text-sm">
      <label class="flex flex-col gap-1">
        <span class="text-xs text-muted-foreground">{{ t("muserver.detail.port") }}</span>
        <Input v-model.number="settings.port" type="number" min="1" max="65535" :disabled="!canEdit"/>
      </label>
      <label class="flex flex-col gap-1">
        <span class="text-xs text-muted-foreground">{{ t("muserver.detail.env") }}</span>
        <Select v-model="settings.env" :disabled="!canEdit">
          <SelectTrigger class="w-full">
            <SelectValue :placeholder="t('muserver.detail.env')"/>
          </SelectTrigger>
          <SelectContent>
            <SelectItem v-for="e in envs" :key="e.EV_NAME" :value="e.EV_NAME">
              {{ e.EV_NAME }} ({{ e.EV_VER }})
            </SelectItem>
          </SelectContent>
        </Select>
      </label>
      <label class="flex flex-col gap-1">
        <span class="text-xs text-muted-foreground">{{ t("muserver.detail.minMemory") }}</span>
        <Input v-model.number="settings.minMemory" type="number" min="1" :disabled="!canEdit"/>
      </label>
      <label class="flex flex-col gap-1">
        <span class="text-xs text-muted-foreground">{{ t("muserver.detail.maxMemory") }}</span>
        <Input v-model.number="settings.maxMemory" type="number" min="1" :disabled="!canEdit"/>
      </label>
      <label class="flex flex-col gap-1 md:col-span-2">
        <span class="text-xs text-muted-foreground">{{ t("muserver.detail.jvmFlags") }}</span>
        <Input v-model="settings.jvmFlags" type="text" :disabled="!canEdit"/>
      </label>
      <label class="flex items-center gap-2">
        <Checkbox v-model="settings.hasGui" :disabled="!canEdit"/>
        {{ t("muserver.detail.hasGui") }}
      </label>
      <label class="flex items-center gap-2">
        <Checkbox v-model="settings.autoRestart" :disabled="!canEdit"/>
        {{ t("muserver.detail.autoRestart") }}
      </label>
      <label class="flex flex-col gap-1">
        <span class="text-xs text-muted-foreground">{{ t("muserver.detail.maxRestartAttempts") }}</span>
        <Input v-model.number="settings.maxRestartAttempts" type="number" min="0"
               :disabled="!canEdit || !settings.autoRestart"/>
      </label>
    </div>

    <p v-if="settingsError" class="text-sm text-red-600">{{ settingsError }}</p>
  </div>
</template>
