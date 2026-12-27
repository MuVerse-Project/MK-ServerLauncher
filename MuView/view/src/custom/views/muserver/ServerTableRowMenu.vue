<script setup lang="ts">
import {Button} from "@shadcn/button";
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
import {
  Dialog,
  DialogClose,
  DialogContent,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  DialogTrigger
} from "@shadcn/dialog";
import {useRouter} from "vue-router";
import {useI18n} from "vue-i18n";
import {
  deleteMuServer,
  removeMuServer,
  restartMuServer,
  startMuServer,
  stopMuServer
} from "@view/muserver/server.ts";

const props = defineProps<{
  msid: string
  running: boolean
  stopped: boolean
  /** 还在创建中：这时只允许「取消创建」和「查看」，启停与删除都先挡掉 */
  creating?: boolean
}>()

const {t} = useI18n()

const onStart = () => {
  if (!props.stopped) return
  startMuServer(props.msid)
}

const onStop = () => {
  if (!props.running) return
  stopMuServer(props.msid, false)
}

const onForceStop = () => {
  // 明确停止 / 创建中的没有可强杀的进程，后端也会拒
  if (props.stopped || props.creating) return
  stopMuServer(props.msid, true)
}

const onRestart = () => {
  if (!props.running) return
  restartMuServer(props.msid)
}

const router = useRouter()
const onDetail = () => router.push(`/server/${encodeURIComponent(props.msid)}`)
</script>

<template>
  <div class="flex flex-row gap-2 justify-end items-center">
    <Button variant="ghost" size="sm" @click="onDetail">{{ t("muserver.rowMenu.detail") }}</Button>
    <Button variant="outline" size="sm" :disabled="!props.stopped || props.creating" @click="onStart">
      {{ t("muserver.rowMenu.start") }}
    </Button>
    <Button variant="outline" size="sm" :disabled="!props.running" @click="onStop">
      {{ t("muserver.rowMenu.stop") }}
    </Button>
    <Button variant="outline" size="sm" :disabled="!props.running" @click="onRestart">
      {{ t("muserver.rowMenu.restart") }}
    </Button>
    <AlertDialog>
      <AlertDialogTrigger as-child>
        <!-- 卡在 ERROR / STOPPING 时也可能还有残留进程，「运行中」之外也要留强停入口 -->
        <Button variant="outline" size="sm" :disabled="props.stopped || props.creating">
          {{ t("muserver.rowMenu.forceStop") }}
        </Button>
      </AlertDialogTrigger>
      <AlertDialogContent>
        <AlertDialogHeader>
          <AlertDialogTitle>{{ t("muserver.rowMenu.forceStopTitle") }}</AlertDialogTitle>
          <AlertDialogDescription>{{ t("muserver.rowMenu.forceStopDesc") }}</AlertDialogDescription>
        </AlertDialogHeader>
        <AlertDialogFooter>
          <AlertDialogCancel>{{ t("muserver.rowMenu.cancel") }}</AlertDialogCancel>
          <AlertDialogAction class="bg-destructive text-white hover:bg-destructive/90"
                             @click="onForceStop">
            {{ t("muserver.rowMenu.forceStopConfirm") }}
          </AlertDialogAction>
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>

      <!-- 移出列表：不删目录，随时能扫回来 -->
      <AlertDialog>
        <AlertDialogTrigger as-child>
          <Button variant="ghost" size="sm" :disabled="!props.stopped || props.creating">
            {{ t("muserver.rowMenu.remove") }}
          </Button>
        </AlertDialogTrigger>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>{{ t("muserver.rowMenu.removeTitle") }}</AlertDialogTitle>
            <AlertDialogDescription>{{ t("muserver.rowMenu.removeDesc") }}</AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>{{ t("muserver.rowMenu.cancel") }}</AlertDialogCancel>
            <AlertDialogAction @click="removeMuServer(props.msid)">
              {{ t("muserver.rowMenu.remove") }}
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>

      <!-- 彻底删除：连目录一起删，只给已停止的服务器 -->
      <AlertDialog>
        <AlertDialogTrigger as-child>
          <Button variant="ghost" size="sm" class="text-destructive" :disabled="!props.stopped || props.creating">
            {{ t("muserver.rowMenu.delete") }}
          </Button>
        </AlertDialogTrigger>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>{{ t("muserver.rowMenu.deleteTitle2") }}</AlertDialogTitle>
            <AlertDialogDescription>{{ t("muserver.rowMenu.deleteDesc2") }}</AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>{{ t("muserver.rowMenu.cancel") }}</AlertDialogCancel>
            <AlertDialogAction class="bg-destructive text-white hover:bg-destructive/90"
                               @click="deleteMuServer(props.msid)">
              {{ t("muserver.rowMenu.delete") }}
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
    </AlertDialog>
  </div>
</template>

<style scoped>

</style>
