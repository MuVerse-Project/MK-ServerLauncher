<script setup lang="ts">
import {computed, nextTick, onMounted, onUnmounted, ref} from "vue";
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
} from "@view/muserver/server.ts";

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
const handleMsg = (raw: any) => {
  const data = raw?.MP_DATA;
  if (!data) return;
  const op = data.MS_OP;
  if (op === undefined || op === null) return;
  if (typeof op === "number") {
    if (server.value) server.value.status = op;
  } else if (typeof op === "object" && typeof op.msg === "string") {
    pushLog(String(op.lvl ?? "INFO"), op.msg);
  }
};

/**
 * 把队列里的包一次取干净。
 *
 * 以前每次只取一条：`getMsg()` 只保留最新消息，日志连发时前几条直接被盖掉，
 * 一秒钟只处理一条也就成了漏日志的第二个原因。
 */
const poll = () => {
  if (!ws) return;
  try {
    let raw: any;
    while ((raw = ws.getMsg())) handleMsg(raw);
    scrollToBottom();
  } catch (e) {
    console.warn("[MuView] server ws error:", e);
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


const goSettings = () => router.push(`/server/${encodeURIComponent(msid)}/settings`);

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


    <div class="flex items-center gap-3 flex-wrap">
      <span class="font-bold">{{ t("muserver.detail.settings") }}</span>
      <span v-if="!isStopped" class="text-xs text-amber-600">{{ t("muserver.detail.settingsHint") }}</span>
      <Button class="ml-auto" size="sm" variant="outline" @click="goSettings">
        {{ t("muserver.detail.openSettings") }}
      </Button>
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
