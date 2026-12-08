<script setup lang="ts">
import {computed, onMounted, onUnmounted, ref} from "vue";
import {Button} from "@shadcn/button";
import {Input} from "@shadcn/input";
import {Badge} from "@shadcn/badge";
import {Table, TableBody, TableCell, TableHead, TableHeader, TableRow} from "@shadcn/table";
import {useI18n} from "vue-i18n";
import {refreshMuServerList, MuServerList, statusKey, statusVariant, ServerStatusCode} from "@view/muserver/server.ts";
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
      <Table>
        <TableHeader>
          <TableRow class="bg-muted/40 hover:bg-muted/40">
            <TableHead class="whitespace-nowrap">{{ t("muserver.table.name") }}</TableHead>
            <TableHead class="whitespace-nowrap">{{ t("muserver.table.version") }}</TableHead>
            <TableHead class="whitespace-nowrap">{{ t("muserver.table.type") }}</TableHead>
            <TableHead class="whitespace-nowrap">{{ t("muserver.table.port") }}</TableHead>
            <TableHead class="whitespace-nowrap">{{ t("muserver.table.status") }}</TableHead>
            <TableHead class="text-right whitespace-nowrap">{{ t("muserver.table.actions") }}</TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          <TableRow v-if="filtered.length === 0">
            <TableCell :colspan="6" class="py-8 text-center text-muted-foreground">
              {{ t("muserver.empty") }}
            </TableCell>
          </TableRow>
          <TableRow v-for="s in filtered" :key="s.msid">
            <TableCell>
              <div class="font-medium">{{ s.name }}</div>
              <div v-if="s.desc" class="text-xs text-muted-foreground">{{ s.desc }}</div>
            </TableCell>
            <TableCell class="whitespace-nowrap">{{ s.version }}</TableCell>
            <TableCell class="whitespace-nowrap">{{ typeLabel(s.type) }}</TableCell>
            <TableCell class="whitespace-nowrap">{{ s.port }}</TableCell>
            <TableCell class="whitespace-nowrap">
              <Badge :variant="statusVariant(s.status)">
                {{ statusKey(s.status) ? t(statusKey(s.status)) : "-" }}
              </Badge>
            </TableCell>
            <TableCell class="text-right">
              <ServerTableRowMenu
                  :msid="s.msid"
                  :running="isRunning(s.status)"
                  :stopped="isStopped(s.status)"
                  :creating="s.status === ServerStatusCode.CREATING"
              />
            </TableCell>
          </TableRow>
        </TableBody>
      </Table>
    </div>
  </div>
</template>
