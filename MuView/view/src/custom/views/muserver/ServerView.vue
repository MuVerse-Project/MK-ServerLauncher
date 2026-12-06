<script setup lang="ts">
import {computed, onMounted, onUnmounted, ref} from "vue";
import {Button} from "@shadcn/button";
import {Input} from "@shadcn/input";
import {useI18n} from "vue-i18n";
import {refreshMuServerList, MuServerList, statusKey, statusColor, ServerStatusCode} from "@view/muserver/server.ts";
import ServerTableRowMenu from "@view/muserver/ServerTableRowMenu.vue";
import ServerCreator from "@view/muserver/ServerCreator.vue";

const {t} = useI18n()

refreshMuServerList();

// 列表页没有推送，靠轮询跟上状态；切到后台就不刷，省得白跑。
let pollTimer = -1;
onMounted(() => {
  pollTimer = window.setInterval(() => {
    if (document.visibilityState === "visible") refreshMuServerList();
  }, 5000);
});
onUnmounted(() => {
  if (pollTimer !== -1) {
    clearInterval(pollTimer);
    pollTimer = -1;
  }
});

const keyword = ref("")

const isRunning = (code?: number) =>
    code === ServerStatusCode.RUNNING || code === ServerStatusCode.STARTING;

const isStopped = (code?: number) => code === ServerStatusCode.STOPPED;

const total = computed(() => MuServerList.value.length);
const runningCount = computed(() => MuServerList.value.filter((s) => isRunning(s.status)).length);

const filtered = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  if (!kw) return MuServerList.value
  return MuServerList.value.filter((s) =>
      (s.name ?? "").toLowerCase().includes(kw)
      || (s.desc ?? "").toLowerCase().includes(kw)
      || (s.type ?? "").toLowerCase().includes(kw))
})

const typeLabel = (id: string) => id ? id.charAt(0).toUpperCase() + id.slice(1) : "-";
</script>

<template>
  <div class="flex flex-col gap-5 w-full">
    <blockquote class="border-l-2 border-black dark:border-white pl-3 font-bold">
      {{ t("muserver.title") }}
    </blockquote>

    <div class="flex items-center gap-3 flex-wrap">
      <span class="text-sm text-muted-foreground">
        {{ t("muserver.summary", {total, running: runningCount}) }}
      </span>
      <Input
          v-model="keyword"
          class="w-56"
          type="text"
          :placeholder="t('muserver.filterPlaceholder')"
      />
      <div class="ml-auto flex items-center gap-2">
        <ServerCreator/>
        <Button size="sm" variant="outline" @click="refreshMuServerList()">{{ t("muserver.refresh") }}</Button>
      </div>
    </div>

    <div class="w-full rounded-md border overflow-x-auto">
      <table class="w-full text-sm">
        <thead>
        <tr class="border-b bg-muted/40">
          <th class="text-left px-3 py-2 font-medium whitespace-nowrap">{{ t("muserver.table.name") }}</th>
          <th class="text-left px-3 py-2 font-medium whitespace-nowrap">{{ t("muserver.table.version") }}</th>
          <th class="text-left px-3 py-2 font-medium whitespace-nowrap">{{ t("muserver.table.type") }}</th>
          <th class="text-left px-3 py-2 font-medium whitespace-nowrap">{{ t("muserver.table.port") }}</th>
          <th class="text-left px-3 py-2 font-medium whitespace-nowrap">{{ t("muserver.table.status") }}</th>
          <th class="text-right px-3 py-2 font-medium whitespace-nowrap">{{ t("muserver.table.actions") }}</th>
        </tr>
        </thead>
        <tbody>
        <tr v-if="filtered.length === 0">
          <td colspan="6" class="px-3 py-8 text-center text-muted-foreground">
            {{ t("muserver.empty") }}
          </td>
        </tr>
        <tr
            v-for="s in filtered"
            :key="s.msid"
            class="border-b last:border-b-0 hover:bg-muted/30"
        >
          <td class="px-3 py-2">
            <div class="font-medium">{{ s.name }}</div>
            <div v-if="s.desc" class="text-xs text-muted-foreground">{{ s.desc }}</div>
          </td>
          <td class="px-3 py-2 whitespace-nowrap">{{ s.version }}</td>
          <td class="px-3 py-2 whitespace-nowrap">{{ typeLabel(s.type) }}</td>
          <td class="px-3 py-2 whitespace-nowrap">{{ s.port }}</td>
          <td class="px-3 py-2 whitespace-nowrap">
            <span :class="['font-medium', statusColor(s.status)]">
              {{ statusKey(s.status) ? t(statusKey(s.status)) : "-" }}
            </span>
          </td>
          <td class="px-3 py-2 text-right">
            <ServerTableRowMenu
                :msid="s.msid"
                :running="isRunning(s.status)"
                :stopped="isStopped(s.status)"
            />
          </td>
        </tr>
        </tbody>
      </table>
    </div>
  </div>
</template>
