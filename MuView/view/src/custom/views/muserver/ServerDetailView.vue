<script setup lang="ts">
import {computed, nextTick, onMounted, onUnmounted, ref, watch} from "vue";
import {useRoute, useRouter} from "vue-router";
import {useI18n} from "vue-i18n";
import {Button} from "@shadcn/button";
import {MuWSConnection} from "@/api/MuCoreConnector.ts";
import {
  MuServerList,
  refreshMuServerList,
  ServerStatusCode,
  startMuServer,
  statusColor,
  statusKey,
  stopMuServer,
  updateMuServer,
} from "@view/muserver/server.ts";
import {MuEnvList, refreshMuEnvList} from "@view/muenv/muenv.ts";
import {Input} from "@shadcn/input";
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue
} from "@shadcn/select";
import {toast} from "vue-sonner";

const {t} = useI18n()
const route = useRoute();
const router = useRouter();
const msid = String(route.params.msid || "");

const server = computed(() => MuServerList.value.find((s) => s.msid === msid));

interface LogLine {
  lvl: string;
  msg: string;
  time: string;
}

const logs = ref<LogLine[]>([]);
const logBox = ref<HTMLElement | null>(null);
const follow = ref(true);

let ws: ReturnType<typeof MuWSConnection> | null = null;
let tsk = -1;

const pushLog = (lvl: string, msg: string) => {
  const d = new Date();
  const time = [d.getHours(), d.getMinutes(), d.getSeconds()]
      .map((n) => String(n).padStart(2, "0"))
      .join(":");
  logs.value.push({lvl, msg, time});
  if (logs.value.length > 1000) {
    logs.value.splice(0, logs.value.length - 1000);
  }
};

const scrollToBottom = async () => {
  if (!follow.value) return;
  await nextTick();
  if (logBox.value) logBox.value.scrollTop = logBox.value.scrollHeight;
};

/**
 * 轮询 WS 收到的最新包。
 *
 * `mucore.muserver:status` 的 MP_DATA 是 `{ MS_ID, MS_OP: number }`；
 * `mucore.muserver:console.log` 的 MS_OP 才是 `{ lvl, msg }`。
 */
const poll = () => {
  if (!ws) return;
  const raw: any = ws.getMsg();
  if (!raw) return;
  const data = raw.MP_DATA;
  if (!data) return;
  const op = data.MS_OP;
  if (op === undefined || op === null) return;
  if (typeof op === "number") {
    if (server.value) server.value.status = op;
  } else if (typeof op === "object" && typeof op.msg === "string") {
    pushLog(String(op.lvl ?? "INFO"), op.msg);
    scrollToBottom();
  }
};

const isRunning = computed(() => {
  const c = server.value?.status;
  return c === ServerStatusCode.RUNNING || c === ServerStatusCode.STARTING;
});
const isStopped = computed(() => server.value?.status === ServerStatusCode.STOPPED);

const onStart = () => startMuServer(msid);
const onStop = () => stopMuServer(msid, false);
const onForceStop = () => stopMuServer(msid, true);
const goBack = () => router.push("/server");


// ---------------- 服务器设置 ----------------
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
  }
}

watch(server, syncSettings, {immediate: true})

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
      },
    })
    if (ok) {
      toast.success(t("muserver.detail.saved"))
      await refreshMuServerList()
    } else {
      settingsError.value = t("muserver.detail.saveFailed")
    }
  } finally {
    saving.value = false
  }
}

onMounted(async () => {
  await refreshMuServerList();
  ws = MuWSConnection(`api/v1/server/${encodeURIComponent(msid)}`);
  tsk = window.setInterval(poll, 500);
});

onUnmounted(() => {
  if (tsk !== -1) {
    clearInterval(tsk);
    tsk = -1;
  }
  ws?.close();
  ws = null;
});
</script>

<template>
  <div class="flex flex-col gap-5 w-full">
    <div class="flex items-center gap-3 flex-wrap">
      <Button variant="ghost" size="sm" @click="goBack">{{ t("muserver.detail.back") }}</Button>
      <blockquote class="border-l-2 border-black dark:border-white pl-3 font-bold">
        {{ server?.name || msid }}
      </blockquote>
      <span v-if="server" :class="['font-medium', statusColor(server.status)]">
        {{ statusKey(server.status) ? t(statusKey(server.status)) : "-" }}
      </span>
      <div class="ml-auto flex gap-2">
        <Button size="sm" variant="outline" :disabled="!isStopped" @click="onStart">{{ t("muserver.rowMenu.start") }}</Button>
        <Button size="sm" variant="outline" :disabled="!isRunning" @click="onStop">{{ t("muserver.rowMenu.stop") }}</Button>
        <Button size="sm" variant="ghost" @click="onForceStop">{{ t("muserver.rowMenu.forceStop") }}</Button>
      </div>
    </div>

    <div v-if="server" class="grid grid-cols-2 md:grid-cols-4 gap-3 text-sm">
      <div class="rounded-md border p-3">
        <div class="text-xs text-muted-foreground">{{ t("muserver.detail.version") }}</div>
        <div class="font-medium">{{ server.version }}</div>
      </div>
      <div class="rounded-md border p-3">
        <div class="text-xs text-muted-foreground">{{ t("muserver.detail.port") }}</div>
        <div class="font-medium">{{ server.port }}</div>
      </div>
      <div class="rounded-md border p-3">
        <div class="text-xs text-muted-foreground">{{ t("muserver.detail.type") }}</div>
        <div class="font-medium">{{ server.type }}</div>
      </div>
      <div class="rounded-md border p-3">
        <div class="text-xs text-muted-foreground">{{ t("muserver.detail.env") }}</div>
        <div class="font-medium">{{ server.env || "-" }}</div>
      </div>
    </div>


    <div class="flex flex-col gap-3">
      <div class="flex items-center gap-3 flex-wrap">
        <span class="font-bold">{{ t("muserver.detail.settings") }}</span>
        <span v-if="!canEdit" class="text-xs text-amber-600">{{ t("muserver.detail.settingsHint") }}</span>
        <Button class="ml-auto" size="sm" :disabled="!canEdit || saving" @click="saveSettings">
          {{ t("muserver.detail.save") }}
        </Button>
      </div>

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
          <input v-model="settings.hasGui" type="checkbox" :disabled="!canEdit"/>
          {{ t("muserver.detail.hasGui") }}
        </label>
      </div>

      <p v-if="settingsError" class="text-sm text-red-600">{{ settingsError }}</p>
    </div>

    <div class="flex flex-col gap-2">
      <div class="flex items-center gap-3">
        <span class="font-bold">{{ t("muserver.detail.logs") }}</span>
        <label class="flex items-center gap-1 text-sm text-muted-foreground">
          <input v-model="follow" type="checkbox"/> {{ t("muserver.detail.follow") }}
        </label>
        <Button class="ml-auto" size="sm" variant="outline" @click="logs = []">{{ t("muserver.detail.clear") }}</Button>
      </div>
      <pre
          ref="logBox"
          class="h-[420px] overflow-auto rounded-md border bg-muted/30 p-3 text-xs whitespace-pre-wrap break-all"
      ><template v-if="logs.length === 0">{{ t("muserver.detail.emptyLog") }}</template><template v-for="(l, i) in logs" :key="i"><span class="text-muted-foreground">{{ l.time }}</span><span :class="{'text-red-600': l.lvl === 'ERROR', 'text-amber-600': l.lvl === 'WARN'}"> [{{ l.lvl }}] </span><span>{{ l.msg }}</span>
</template></pre>
    </div>
  </div>
</template>
