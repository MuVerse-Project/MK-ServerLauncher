<script setup lang="ts">
import {computed, nextTick, onMounted, onUnmounted, ref, watch} from "vue";
import {useRoute, useRouter} from "vue-router";
import {useI18n} from "vue-i18n";
import {Button} from "@shadcn/button";
import {Input} from "@shadcn/input";
import {Card} from "@shadcn/card";
import {Progress} from "@shadcn/progress";
import {Badge} from "@shadcn/badge";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
  AlertDialogTrigger
} from "@shadcn/alert-dialog";
import {Loader} from "@/components/ai-elements/loader";
import {Collapsible, CollapsibleContent, CollapsibleTrigger} from "@shadcn/collapsible";
import {Check, ChevronDown, Circle, CircleCheck, CircleX, ListTree} from "@lucide/vue";
import {MuWSConnection} from "@/api/MuCoreConnector.ts";
import {SendMuServerCommandPacket} from "@/custom/api/MuServerPacket.ts";
import {
  MuServerList,
  cancelCreateMuServer,
  fetchCreateProgress,
  type MuCreatePlanStep,
  type MuCreateProgress,
  refreshMuServerList,
  restartMuServer,
  ServerStatusCode,
  startMuServer,
  statusColor,
  statusKey,
  stopMuServer,
} from "@view/muserver/server.ts";
import {ScrollArea} from "@shadcn/scroll-area";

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
/** ScrollArea 暴露的 viewport：日志真正的滚动容器 */
const logScrollRef = ref<{ viewport?: HTMLElement | null } | null>(null);

/**
 * 取当前日志的滚动容器。
 *
 * ScrollArea 暴露的 viewport 运行时可能被包一层 ref，直接当 HTMLElement 用会静默失败——
 * 日志不跟随就是这个问题（2026-12-08）。这里三种形态都兜：直接是元素 / ref 包着 / 从 DOM 找。
 */
const logScroller = (): HTMLElement | null => {
  const raw = logScrollRef.value?.viewport as unknown;
  if (raw instanceof HTMLElement) return raw;
  const inner = (raw as { value?: unknown })?.value;
  if (inner instanceof HTMLElement) return inner;
  const el = (logBox.value?.closest('[data-slot="scroll-area"]') as HTMLElement | null)
      ?.querySelector('[data-slot="scroll-area-viewport"]');
  return (el as HTMLElement | null) ?? logBox.value;
};
const follow = ref(true);

let ws: ReturnType<typeof MuWSConnection> | null = null;
let tsk = -1;

/**
 * 创建进度。
 *
 * 新建服务器时弹窗提交完就关、直接跳到这里，部署在后台跑，所以进度只能在这页看。
 * 只在「创建中 / 创建失败」时拉，创建完成后不再轮询，那一块也随之消失（2026-12-08 改的流程）。
 */
const createProgress = ref<MuCreateProgress | null>(null);
/** 详细流水折叠：默认收起，Stepper 才是主视图 */
const stepsOpen = ref(false);
/** 展开着日志框的步骤 id（点已完成的步骤切换） */
const openStepId = ref<string | null>(null);
const createStepBox = ref<HTMLElement | null>(null);
/** ScrollArea 暴露的 viewport，真正的滚动容器在这儿，不是 createStepBox 那个内层 div */
const createScrollRef = ref<{ viewport?: HTMLElement | null } | null>(null);
let createTimer = -1;

/** 创建中：状态还在 CREATING，或者拿到的进度还没到 done */
/**
 * 创建刚完成、还在「给几秒看结果」的窗口里。
 *
 * 创建做完就把进度清掉的话，用户根本来不及看到「已完成」；这里留一个短暂的展示期。
 */
const createJustDone = ref(false);
let doneTimer = -1;

const isCreating = computed(() => {
  if (createJustDone.value) return false;
  const st = server.value?.status;
  if (st === ServerStatusCode.CREATING) return true;
  const p = createProgress.value;
  return !!p && p.stage !== "done" && !p.error;
});

const createFailed = computed(() => !!createProgress.value?.error);

/** 这整块要不要出现：创建中 / 刚完成 / 失败 三种情况 */
const showCreateCard = computed(() => isCreating.value || createJustDone.value || createFailed.value);

/**
 * 下载阶段的一行摘要：已下载 / 总量 · 速度 · 剩余时间。
 *
 * 总量未知时只报已下载；速度还没采到样（首块数据）时显示「计算中」，别直接报 0 MB/s。
 */
const downloadText = computed(() => {
  const p = createProgress.value;
  if (!p || p.stage !== "downloading") return "";
  const mb = (n: number) => (n / 1048576).toFixed(1);
  const parts: string[] = [];
  if (p.bytesTotal && p.bytesTotal > 0) {
    parts.push(`${mb(p.bytesDownloaded || 0)} / ${mb(p.bytesTotal)} MB`);
  } else if (p.bytesDownloaded) {
    parts.push(`${mb(p.bytesDownloaded)} MB`);
  }
  if (p.speedBps && p.speedBps > 0) {
    parts.push(`${mb(p.speedBps)} MB/s`);
    if (p.etaSeconds && p.etaSeconds > 0) {
      const s = p.etaSeconds;
      parts.push(s >= 60 ? `${Math.floor(s / 60)}m${String(s % 60).padStart(2, "0")}s` : `${s}s`);
    }
  } else if (parts.length) {
    parts.push(t("muserver.detail.speedCalc"));
  }
  return parts.join(" · ");
});

/** Stepper 的一步状态 */
type StepState = "done" | "running" | "pending" | "failed";

interface StepperRow {
  id: string
  label: string
  state: StepState
  /** 该步骤的最近流水（最多 5 条） */
  logs: string[]
}

/**
 * Stepper 状态推断。
 *
 * 1. 当前步：plan 里找 id === progress.stage 的序号。找不到时（accepted / saving / done / error 这类
 *    不在计划里的 stage）退回「steps 流水里最后出现过的 plan 步骤」；stage === "done" 表示全完成。
 * 2. 一步的状态：序号 < 当前 → done；=== 当前 → running，有 error 时改成 failed；> 当前 → pending。
 * 3. 日志：每一步取自己 stage 的流水（最近 5 条）；downloading 不铺（百分比归进度条），
 *    installing 取主日志里带 [install] 前缀的行（后端把编译输出按行推到这里）。
 *    当前步若一条流水都没有，用 progress.message 兜底。
 */
const stepperRows = computed<StepperRow[]>(() => {
  const p = createProgress.value;
  const plan: MuCreatePlanStep[] = p?.stepsPlan ?? [];
  if (!plan.length) return [];

  const steps = p?.steps ?? [];
  const finished = p?.stage === "done";
  const failed = !!p?.error;

  let currentIdx = plan.findIndex((s) => s.id === p?.stage);
  if (currentIdx === -1 && !finished) {
    for (let i = steps.length - 1; i >= 0; i--) {
      const idx = plan.findIndex((s) => s.id === steps[i].stage);
      if (idx !== -1) {
        currentIdx = idx;
        break;
      }
    }
  }

  const logOf = (id: string): string[] => {
    if (id === "downloading") return [];
    if (id === "installing") {
      const tag = "[install]";
      return logs.value
          .filter((l) => l.msg.includes(tag))
          .map((l) => l.msg.slice(l.msg.indexOf(tag) + tag.length).trim())
          .slice(-5);
    }
    return steps.filter((s) => s.stage === id).slice(-5).map((s) => s.message);
  };

  return plan.map((step, i) => {
    let state: StepState = "pending";
    if (finished) state = "done";
    else if (i < currentIdx) state = "done";
    else if (i === currentIdx) state = failed ? "failed" : "running";

    let stepLogs = logOf(step.id);
    if (!stepLogs.length && state === "running" && p?.message) stepLogs = [p.message];
    return {id: step.id, label: step.label, state, logs: stepLogs};
  });
});

const toggleStep = (row: StepperRow) => {
  if (row.state !== "done") return;
  openStepId.value = openStepId.value === row.id ? null : row.id;
};

const stepTime = (at: number) => {
  const d = new Date(at);
  return [d.getHours(), d.getMinutes(), d.getSeconds()]
      .map((n) => String(n).padStart(2, "0"))
      .join(":");
};

const loadCreateProgress = async () => {
  const p = await fetchCreateProgress(msid);
  if (p) createProgress.value = p;
  return p;
};

/** 取消创建：后端会停下部署并清掉半截目录，这里收尾后回列表 */
const onCancelCreate = async () => {
  await cancelCreateMuServer(msid);
  stopCreatePolling();
  createProgress.value = null;
  await router.push("/server");
};

/**
 * 取创建步骤真正的滚动容器。
 *
 * ScrollArea 用 defineExpose 暴露的 viewport 在运行时可能被包一层 ref，
 * 直接当 HTMLElement 用会静默失败（滚不动就是这么来的）。这里两种形态都兜住。
 */
const createViewport = (): HTMLElement | null => {
  const raw = createScrollRef.value?.viewport as unknown;
  if (!raw) return createStepBox.value;
  if (raw instanceof HTMLElement) return raw;
  const inner = (raw as { value?: unknown })?.value;
  if (inner instanceof HTMLElement) return inner;
  // 最后兜底：从 DOM 里找 ScrollArea 的 viewport
  const el = (createStepBox.value?.closest('[data-slot="scroll-area"]') as HTMLElement | null)
      ?.querySelector('[data-slot="scroll-area-viewport"]');
  return (el as HTMLElement | null) ?? createStepBox.value;
};

const scrollCreateToBottom = async () => {
  await nextTick();
  const vp = createViewport();
  if (vp) vp.scrollTop = vp.scrollHeight;
};

/**
 * 标记「刚创建完」。
 *
 * 保留 4 秒：一秒太短看着像闪一下就没了，太久又占地方。
 * 这期间进度条停在 100%、标题显示「创建完成」，之后再整块收起。
 */
const CREATE_DONE_HOLD_MS = 4000;

/** 手动收起这块：失败时靠它，不然一直挂着 */
const dismissCreateCard = () => {
  createJustDone.value = false;
  createProgress.value = null;
};

const markCreateDone = () => {
  createJustDone.value = true;
  if (doneTimer !== -1) clearTimeout(doneTimer);
  doneTimer = window.setTimeout(() => {
    createJustDone.value = false;
    doneTimer = -1;
    // 展示完就把进度档清掉，下次进来不会再闪出这块
    createProgress.value = null;
  }, CREATE_DONE_HOLD_MS);
};

const stopCreatePolling = () => {
  if (createTimer !== -1) {
    clearInterval(createTimer);
    createTimer = -1;
  }
};

const startCreatePolling = () => {
  stopCreatePolling();
  createTimer = window.setInterval(async () => {
    const wasCreating = isCreating.value;
    const p = await loadCreateProgress();
    if (!p) return;
    // 刚创建完：刷新列表让状态从 CREATING 变过去，留几秒展示「已完成」，再整块收起
    if (p.stage === "done") {
      stopCreatePolling();
      markCreateDone();
      void refreshMuServerList();
      return;
    }
    // 失败：不自动消失，得让人看到原因
    if (p.error) {
      stopCreatePolling();
      void refreshMuServerList();
      return;
    }
    // 步骤流水变了就滚到底，跟日志一样的习惯
    if (wasCreating) scrollCreateToBottom();
  }, 700);
};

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
  const vp = logScroller();
  if (vp) vp.scrollTop = vp.scrollHeight;
};

/**
 * 离底部多少像素以内还算「在看最新」。
 *
 * 只看一眼就用 48px：留一点余量，手指松开的位置总不会刚好压线。
 */
const NEAR_BOTTOM_PX = 48;

const isNearBottom = () => {
  const el = logScroller();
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
 * 滚动事件挂在真正滚的那个容器上。
 *
 * 换成 ScrollArea 之后，滚动发生在它内部的 viewport，绑在 <pre> 上的 @scroll 根本不触发，
 * 「用户往上翻就暂停跟随」就形同虚设——于是每来一条日志都被硬拽到底（2026-12-08 修的）。
 */
/** 挂过 scroll 监听的那个元素，卸载时按它摘，别再去重新算一次 */
let logScrollEl: HTMLElement | null = null;

onMounted(async () => {
  await nextTick();
  const vp = logScroller();
  if (vp && vp !== logBox.value) {
    logScrollEl = vp;
    vp.addEventListener("scroll", onLogScroll, {passive: true});
  }
});

onUnmounted(() => {
  logScrollEl?.removeEventListener("scroll", onLogScroll);
  logScrollEl = null;
});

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
/**
 * 强制关闭是否可用：明确 STOPPED 或还没起进程（CREATING / PREPARING）时才禁用。
 * ERROR / 卡在 STOPPING / 自动重启间隔（IN_ERROR）都可能有残留进程，要留给用户一键硬关。
 */
const canForceStop = computed(() => {
  const c = server.value?.status;
  return c !== undefined
      && c !== ServerStatusCode.STOPPED
      && c !== ServerStatusCode.CREATING
      && c !== ServerStatusCode.PREPARING;
});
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
  // 只在还在创建时才拉进度，正常服务器一次都不打这个接口
  if (server.value?.status === ServerStatusCode.CREATING) {
    await loadCreateProgress();
    startCreatePolling();
  }
});

onUnmounted(() => {
  if (tsk !== -1) {
    clearInterval(tsk);
    tsk = -1;
  }
  stopCreatePolling();
  ws?.close();
  ws = null;
});
</script>

<template>
  <!--
      外层原来写死 h-[calc(100dvh-6rem)]，把高度卡死了：日志区 flex-1 占满之后，
      最底下那行命令输入框的焦点阴影没地方放，被裁掉一半。
      这里给整块加 pb（底部内边距）+ overflow-visible，让阴影有落脚处。
    -->
  <div class="flex w-full flex-col gap-4 h-[calc(100dvh-6rem)] min-h-[520px] pb-1.5">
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
        <Button size="sm" variant="destructive" :disabled="!canForceStop" @click="onForceStop">{{ t("muserver.rowMenu.forceStop") }}</Button>
      </div>
    </div>

    <!--
      创建进度：只在「创建中 / 创建失败」时出现，创建完就整块消失。
      新建服务器的弹窗提交完就关了，用户是被直接带到这里的，所以进度必须在这儿。

      视觉上用 AI Elements 的 Loader（转圈的等待提示），步骤区用 ScrollArea 撑满剩余高度。
      整块**定高**（h-[22rem]），步骤流水在里面自己滚，不跟着内容伸缩。
      整块**定高**（h-[22rem]），步骤流水在里面自己滚，不跟着内容伸缩。
    -->
    <Card v-if="showCreateCard" class="flex h-[22rem] min-h-0 flex-col gap-0 overflow-hidden py-3 px-4">
      <!-- 标题行：左边是状态图标与文字，右边是「取消创建」或「收起」 -->
      <div class="flex shrink-0 items-center gap-2">
        <Loader v-if="isCreating" class="size-4 text-muted-foreground"/>
        <CircleCheck v-else-if="createJustDone" class="size-4 text-emerald-600"/>
        <CircleX v-else class="size-4 text-destructive"/>
        <span class="font-bold" :class="{'text-emerald-600': createJustDone}">
          {{
            createJustDone ? t("muserver.detail.createDone")
                : createFailed ? t("muserver.detail.createFailed")
                    : t("muserver.detail.creating")
          }}
        </span>
        <Badge v-if="createProgress?.stage" variant="secondary" class="font-mono text-[10px]">
          {{ createProgress?.stage }}
        </Badge>

        <div class="ml-auto flex items-center gap-3">
          <span v-if="downloadText" class="font-mono text-xs text-muted-foreground">
            {{ downloadText }}
          </span>
          <Button v-if="!isCreating" variant="ghost" size="sm" @click="dismissCreateCard">
            {{ t("muserver.detail.dismiss") }}
          </Button>
          <AlertDialog v-if="isCreating">
            <AlertDialogTrigger as-child>
              <Button variant="ghost" size="sm" class="text-destructive">
                {{ t("muserver.rowMenu.cancelCreate") }}
              </Button>
            </AlertDialogTrigger>
            <AlertDialogContent>
              <AlertDialogHeader>
                <AlertDialogTitle>{{ t("muserver.rowMenu.cancelCreateTitle") }}</AlertDialogTitle>
                <AlertDialogDescription>{{ t("muserver.rowMenu.cancelCreateDesc") }}</AlertDialogDescription>
              </AlertDialogHeader>
              <AlertDialogFooter>
                <AlertDialogCancel>{{ t("muserver.rowMenu.cancel") }}</AlertDialogCancel>
                <AlertDialogAction class="bg-destructive text-white hover:bg-destructive/90"
                                   @click="onCancelCreate">
                  {{ t("muserver.rowMenu.cancelCreateConfirm") }}
                </AlertDialogAction>
              </AlertDialogFooter>
            </AlertDialogContent>
          </AlertDialog>
        </div>
      </div>

      <!-- 进度条：定高区里的第一块 -->
      <div class="mt-2 shrink-0 space-y-1">
        <Progress :model-value="createProgress?.percent ?? 0"/>
        <div class="flex items-center gap-3 text-xs text-muted-foreground">
          <span>{{ createProgress?.percent ?? 0 }}%</span>
          <span class="truncate">{{ createProgress?.message || "" }}</span>
        </div>
      </div>

      <!--
        竖排 Stepper：步骤来自后端 stepsPlan，状态按「当前 stage 在计划里的位置」推。
        高度链条同流水区：区块 flex-1 min-h-0 -> 内部 ScrollArea h-full。
      -->
      <ScrollArea v-if="stepperRows.length" class="mt-2 min-h-0 flex-1 rounded-md border bg-muted/10">
        <div class="flex flex-col gap-1 p-3">
          <div
              v-for="(row, i) in stepperRows"
              :key="row.id"
              class="flex gap-2.5"
          >
            <!-- 图标列 + 竖线 -->
            <div class="flex flex-col items-center">
              <CircleCheck v-if="row.state === 'done'" class="size-4 shrink-0 text-emerald-600"/>
              <Loader v-else-if="row.state === 'running'" class="size-4 shrink-0 text-muted-foreground"/>
              <CircleX v-else-if="row.state === 'failed'" class="size-4 shrink-0 text-destructive"/>
              <Circle v-else class="size-4 shrink-0 text-muted-foreground/50"/>
              <div v-if="i < stepperRows.length - 1"
                   class="my-0.5 w-px flex-1"
                   :class="row.state === 'done' ? 'bg-emerald-600/60' : 'bg-border'"/>
            </div>

            <!-- 内容列 -->
            <div class="min-w-0 flex-1 pb-1.5">
              <div class="flex items-center gap-1.5">
                <span
                    class="text-sm"
                    :class="{
                      'text-muted-foreground': row.state === 'pending',
                      'font-medium': row.state === 'running' || row.state === 'failed',
                      'text-destructive': row.state === 'failed',
                    }"
                >{{ row.label }}</span>
                <span v-if="row.state === 'running'" class="text-xs text-muted-foreground">
                  {{ t("muserver.detail.stepRunning") }}
                </span>
                <span v-if="row.state === 'failed'" class="text-xs text-destructive">
                  {{ t("muserver.detail.stepFailed") }}
                </span>
                <Button
                    v-if="row.state === 'done' && row.logs.length"
                    variant="ghost" size="sm"
                    class="ml-auto h-5 px-1.5 text-xs text-muted-foreground"
                    @click="toggleStep(row)"
                >
                  <ChevronDown
                      class="size-3.5 transition-transform"
                      :class="{'rotate-180': openStepId === row.id}"
                  />
                </Button>
              </div>

              <!-- 当前步（进行中/失败）默认展开；已完成的点开才显示 -->
              <div
                  v-if="row.logs.length && (row.state === 'running' || row.state === 'failed' || openStepId === row.id)"
                  class="mt-1 rounded-md border bg-muted/30 p-2 font-mono text-xs leading-relaxed break-all text-muted-foreground"
              >
                <div v-for="(line, li) in row.logs" :key="li">{{ line }}</div>
              </div>
            </div>
          </div>
        </div>
      </ScrollArea>

      <p v-if="createFailed" class="mt-2 shrink-0 rounded-md bg-destructive/10 p-2 text-sm text-destructive">
        {{ createProgress?.error }}
      </p>

      <!--
        步骤流水区。
        用 Collapsible 直接写：只要一个能折叠的清单，不需要 Task 那套任务语义。
        高度链条逐级写死，ScrollArea 才拿得到确定高度：
        卡片(flex-col, 定高) -> 本块(flex-1) -> ScrollArea(h-full)，每级都要 min-h-0。
      -->
      <Collapsible v-model:open="stepsOpen" class="mt-3 flex min-h-0 flex-1 flex-col">
        <CollapsibleTrigger as-child>
          <button
              type="button"
              class="group flex w-fit shrink-0 items-center gap-1.5 self-start text-sm text-muted-foreground transition-colors hover:text-foreground"
          >
            <ListTree class="size-4 shrink-0"/>
            <span class="whitespace-nowrap">{{ t("muserver.detail.detailedSteps") }}</span>
            <ChevronDown class="size-4 shrink-0 transition-transform group-data-[state=open]:rotate-180"/>
          </button>
        </CollapsibleTrigger>

        <CollapsibleContent class="mt-2 flex min-h-0 flex-1 flex-col">
          <ScrollArea ref="createScrollRef" class="h-full min-h-0 rounded-md border bg-muted/20">
            <div ref="createStepBox" class="flex flex-col gap-1.5 p-3">
              <!--
                一条一行：时间 [阶段] 正文。
                阶段名不固定宽度、不截断，长名字（downloading）也不会被吃掉。
              -->
              <div
                  v-for="(s, i) in (createProgress?.steps ?? [])"
                  :key="i"
                  class="font-mono text-xs leading-relaxed break-all"
              >
                <span class="opacity-60">{{ stepTime(s.at) }}</span>
                <span
                    class="ml-2"
                    :class="{
                      'text-destructive': s.level === 'ERROR',
                      'text-warning': s.level === 'WARN',
                      'opacity-60': s.level !== 'ERROR' && s.level !== 'WARN',
                    }"
                >[{{ s.stage }}]</span>
                <span class="ml-2">{{ s.message }}</span>
              </div>
              <div v-if="!(createProgress?.steps ?? []).length" class="text-xs text-muted-foreground">
                {{ t("muserver.detail.waitingCreate") }}
              </div>
            </div>
          </ScrollArea>
        </CollapsibleContent>
      </Collapsible>
    </Card>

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

    <div class="flex min-h-0 flex-1 flex-col gap-2 pb-1">
      <div class="flex items-center gap-3">
        <span class="font-bold">{{ t("muserver.detail.logs") }}</span>
        <Button class="ml-auto" size="sm" variant="outline" @click="logs = []">{{ t("muserver.detail.clear") }}</Button>
      </div>
      <Card class="min-h-0 flex-1 gap-0 py-0 overflow-hidden">
        <!--
          日志块也用 ScrollArea：以前这里是原生 overflow-auto，右边会出现一条系统滚动条，
          跟创建步骤那块（reka-ui 的 ScrollArea）不是一个样式。换过来两边统一。
          滚动跟随靠 ScrollArea 暴露的 viewport，不是内层元素。
        -->
        <ScrollArea ref="logScrollRef" class="h-full min-h-0">
          <pre
              ref="logBox"
              class="m-0 bg-muted/30 p-3 text-xs whitespace-pre-wrap break-all"
              @scroll="onLogScroll"
          ><template v-if="logs.length === 0">{{ t("muserver.detail.emptyLog") }}</template><template v-for="(l, i) in logs" :key="i"><span class="text-muted-foreground">{{ l.time }}</span><span :class="{'text-destructive': l.lvl === 'ERROR', 'text-warning': l.lvl === 'WARN'}"> [{{ l.lvl }}] </span><span>{{ l.msg }}</span>
</template></pre>
        </ScrollArea>
      </Card>
      <div class="flex shrink-0 items-center gap-2 pt-0.5">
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
