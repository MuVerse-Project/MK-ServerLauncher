<script setup lang="ts">
import {Button} from "@shadcn/button";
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
import {deleteMuServer, restartMuServer, startMuServer, stopMuServer} from "@view/muserver/server.ts";

const props = defineProps<{
  msid: string
  running: boolean
  stopped: boolean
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
    <Button variant="outline" size="sm" :disabled="!props.stopped" @click="onStart">
      {{ t("muserver.rowMenu.start") }}
    </Button>
    <Button variant="outline" size="sm" :disabled="!props.running" @click="onStop">
      {{ t("muserver.rowMenu.stop") }}
    </Button>
    <Button variant="outline" size="sm" :disabled="!props.running" @click="onRestart">
      {{ t("muserver.rowMenu.restart") }}
    </Button>
    <Button variant="ghost" size="sm" @click="onForceStop">{{ t("muserver.rowMenu.forceStop") }}</Button>

    <Dialog>
      <DialogTrigger as-child>
        <Button variant="ghost" size="sm" class="text-red-600" :disabled="!props.stopped">
          {{ t("muserver.rowMenu.delete") }}
        </Button>
      </DialogTrigger>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>{{ t("muserver.rowMenu.deleteTitle") }}</DialogTitle>
        </DialogHeader>
        <span>{{ t("muserver.rowMenu.deleteDesc") }}</span>
        <DialogFooter>
          <DialogClose>
            <Button variant="outline">{{ t("muserver.rowMenu.cancel") }}</Button>
          </DialogClose>
          <DialogClose>
            <Button variant="destructive" @click="deleteMuServer(props.msid)">
              {{ t("muserver.rowMenu.confirm") }}
            </Button>
          </DialogClose>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  </div>
</template>

<style scoped>

</style>
