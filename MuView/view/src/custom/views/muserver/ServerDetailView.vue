<script setup lang="ts">
import {computed, nextTick, onMounted, onUnmounted, ref, watch} from "vue";
import {useRoute, useRouter} from "vue-router";
import {useI18n} from "vue-i18n";
import {Button} from "@shadcn/button";
import {Input} from "@shadcn/input";
import {Card} from "@shadcn/card";
import {MuWSConnection} from "@/api/MuCoreConnector.ts";
import {SendMuServerCommandPacket} from "@/custom/api/MuServerPacket.ts";
import {
  MuServerList,
  refreshMuServerList,
  restartMuServer,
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
  if (follow.value) void scrollToBottom();
};

const scrollToBottom = async () => {
  if (!follow.value) return;
  await nextTick();
  if (logBox.value) logBox.value.scrollTop = logBox.value.scrollHeight;
};

/**
 * 离底部多少像素以内还算「在看最新」。
 *
 * 只看一眼就用 48px：留一点余量，手指松开的位置总不会刚好压线。
 */
const NEAR_BOTTOM_PX = 48;

const isNearBottom = () => {
  const el = logBox.value;
  if (!el) return true;
  return el.scrollHeight - el.scrollTop - el.clientHeight <= NEAR_BOTTOM_PX;
};

/**
 * 用户自己往上翻就暂停跟随，翻回底部自动接上。
 *
 * 以前 poll 每 500ms 无条件把 scrollTop 拉到 scrollHeight，
 * 不管有没有新日志——想翻历史，刚滚上去就被拽回最新一条。
 */
const onLogScroll = () => {
  follow.value = isNearBottom();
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
  } catch (e) {
    console.warn("[MuView] server ws error:", e);
  }
};

const isRunning = computed(() => {
  const c = server.value?.status;
  return c === ServerStatusCode.RUNNING || c === ServerStatusCode.STARTING;
});
const isStopped = computed(() => server.value?.status === ServerStatusCode.STOPPED);
/** 只有真正 RUNNING 才允许发指令；STARTING 阶段控制台还没接住，后端也会拒 */
const canCommand = computed(() => server.value?.status === ServerStatusCode.RUNNING);

const onStart = () => startMuServer(msid);
const onStop = () => stopMuServer(msid, false);
const onForceStop = () => stopMuServer(msid, true)
const onRestart = () => restartMuServer(msid);
const goBack = () => router.push("/server");


const goSettings = () => router.push(`/server/${encodeURIComponent(msid)}/settings`);

/** 手动勾回「跟随」时立刻补到底部，不用等下一行日志 */
watch(follow, (on) => {
  if (on) void scrollToBottom();
});

const cmd = ref("");

/**
 * 把输入框里的这一行原样送到服务器控制台。
 *
 * 用 sendOnly：`send()` 会顺手 getMsg() 吃掉一条待处理的包，发指令时那可能就是一行日志。
 */
const sendCmd = () => {
  const text = cmd.value.trim();
  if (!text || !ws || !canCommand.value) return;
  if (ws.sendOnly(SendMuServerCommandPacket.create({msid, cmd: text}))) {
    cmd.value = "";
    follow.value = true;
  }
};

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
  <div class="flex w-full flex-col gap-4 h-[calc(100dvh-6rem)] min-h-[520px]">
    <div class="flex items-center gap-3 flex-wrap">
      <Button variant="ghost" size="sm" @click="goBack">{{ t("muserver.detail.back") }}</Button>
      <blockquote class="border-l-2 border-black dark:border-white pl-3 font-bold">
        {{ server?.name || msid }}
      </blockquote>
      <span v-if="server" :class="['font-medium', statusColor(server.status)]">
        {{ statusKey(server.status) ? t(statusKey(server.status)) : "-" }}
      </span>
      <div class="ml-auto flex gap-2">
        <Button size="sm" variant="default" :disabled="!isStopped" @click="onStart">{{ t("muserver.rowMenu.start") }}</Button>
        <Button size="sm" variant="destructive" :disabled="!isRunning" @click="onStop">{{ t("muserver.rowMenu.stop") }}</Button>
        <Button size="sm" variant="outline" :disabled="!isRunning" @click="onRestart">{{ t("muserver.rowMenu.restart") }}</Button>
        <Button size="sm" variant="destructive" @click="onForceStop">{{ t("muserver.rowMenu.forceStop") }}</Button>
      </div>
    </div>

    <div v-if="server" class="grid grid-cols-2 md:grid-cols-4 gap-3 text-sm">
      <Card class="gap-1 py-3 px-3">
        <div class="text-xs text-muted-foreground">{{ t("muserver.detail.version") }}</div>
        <div class="font-medium">{{ server.version }}</div>
      </Card>
      <Card class="gap-1 py-3 px-3">
        <div class="text-xs text-muted-foreground">{{ t("muserver.detail.port") }}</div>
        <div class="font-medium">{{ server.port }}</div>
      </Card>
      <Card class="gap-1 py-3 px-3">
        <div class="text-xs text-muted-foreground">{{ t("muserver.detail.type") }}</div>
        <div class="font-medium">{{ server.type }}</div>
      </Card>
      <Card class="gap-1 py-3 px-3">
        <div class="text-xs text-muted-foreground">{{ t("muserver.detail.env") }}</div>
        <div class="font-medium">{{ server.env || "-" }}</div>
      </Card>
    </div>


    <div class="flex items-center gap-3 flex-wrap">
      <span class="font-bold">{{ t("muserver.detail.settings") }}</span>
      <Button class="ml-auto" size="sm" variant="outline" @click="goSettings">
        {{ t("muserver.detail.openSettings") }}
      </Button>
    </div>

    <div class="flex min-h-0 flex-1 flex-col gap-2">
      <div class="flex items-center gap-3">
        <span class="font-bold">{{ t("muserver.detail.logs") }}</span>
        <Button class="ml-auto" size="sm" variant="outline" @click="logs = []">{{ t("muserver.detail.clear") }}</Button>
      </div>
      <Card class="min-h-0 flex-1 gap-0 py-0 overflow-hidden">
        <pre
            ref="logBox"
            class="log-box m-0 h-full min-h-0 overflow-auto bg-muted/30 p-3 text-xs whitespace-pre-wrap break-all"
            @scroll="onLogScroll"
        ><template v-if="logs.length === 0">{{ t("muserver.detail.emptyLog") }}</template><template v-for="(l, i) in logs" :key="i"><span class="text-muted-foreground">{{ l.time }}</span><span :class="{'text-destructive': l.lvl === 'ERROR', 'text-warning': l.lvl === 'WARN'}"> [{{ l.lvl }}] </span><span>{{ l.msg }}</span>
</template></pre>
      </Card>
      <div class="flex shrink-0 items-center gap-2">
        <Input
            v-model="cmd"
            class="font-mono"
            :disabled="!canCommand"
            :placeholder="t('muserver.detail.commandPlaceholder')"
            @keydown.enter.prevent="sendCmd"
        />
        <Button size="sm" :disabled="!canCommand || !cmd.trim()" @click="sendCmd">
          {{ t("muserver.detail.send") }}
        </Button>
      </div>
    </div>
  </div>
</template>

<style scoped>
/**
 * 日志块滚动条：细、圆角、只在悬停时加深。
 *
 * 保留原生滚动（scrollTop / scrollHeight 与 scroll 事件照旧），只改外观；
 * 不写标准 scrollbar-width——Chromium 一旦同时看到标准属性就会丢掉下面的
 * ::-webkit-scrollbar 规则，圆角也就没了。
 */
.log-box::-webkit-scrollbar {
  width: 8px;
  height: 8px;
}

.log-box::-webkit-scrollbar-track,
.log-box::-webkit-scrollbar-corner {
  background: transparent;
}

.log-box::-webkit-scrollbar-thumb {
  background: color-mix(in oklab, currentColor 20%, transparent);
  border: 2px solid transparent;
  border-radius: 9999px;
  background-clip: content-box;
}

.log-box::-webkit-scrollbar-thumb:hover {
  background: color-mix(in oklab, currentColor 38%, transparent);
  background-clip: content-box;
}

/* 没有 ::-webkit-scrollbar 的浏览器（Firefox）退回标准属性 */
@supports not selector(::-webkit-scrollbar) {
  .log-box {
    scrollbar-width: thin;
    scrollbar-color: color-mix(in oklab, currentColor 30%, transparent) transparent;
  }
}
</style>
