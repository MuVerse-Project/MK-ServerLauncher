<script setup lang="ts">
import {
  Dialog,
  DialogContent,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  DialogTrigger
} from "@shadcn/dialog";
import {Button} from "@shadcn/button";
import {Input} from "@shadcn/input";
import {Plus} from "@lucide/vue";
import {computed, onMounted, ref} from "vue";
import {createMuServer, fetchMuServerTypes, type MuServerType} from "@view/muserver/server.ts";
import {MuEnvList, refreshMuEnvList} from "@view/muenv/muenv.ts";

const isOpen = ref(false);
const submitting = ref(false);
const error = ref("");

const types = ref<MuServerType[]>([]);
const envs = computed(() => MuEnvList.value);

const form = ref({
  name: "",
  desc: "",
  version: "",
  type: "",
  env: "",
  port: 25565,
  minMemory: 1024,
  maxMemory: 2048,
  hasGui: false,
  jvmFlags: "",
});

const reset = () => {
  form.value = {
    name: "",
    desc: "",
    version: "",
    type: types.value[0]?.ID ?? "",
    env: envs.value[0]?.EV_NAME ?? "",
    port: 25565,
    minMemory: 1024,
    maxMemory: 2048,
    hasGui: false,
    jvmFlags: "",
  };
  error.value = "";
};

onMounted(async () => {
  types.value = await fetchMuServerTypes();
  await refreshMuEnvList();
  if (!form.value.type) form.value.type = types.value[0]?.ID ?? "";
  if (!form.value.env) form.value.env = envs.value[0]?.EV_NAME ?? "";
});

const validate = (): string => {
  const f = form.value;
  if (!f.name.trim()) return "服务器名称不能为空";
  if (!f.version.trim()) return "请填写 Minecraft 版本";
  if (!f.type) return "请选择服务器类型";
  if (!f.env) return "请先创建并选择一个 Java 环境";
  if (!Number.isInteger(f.port) || f.port < 1 || f.port > 65535) return "端口必须在 1 - 65535 之间";
  if (f.minMemory <= 0 || f.maxMemory <= 0) return "内存必须大于 0";
  if (f.minMemory > f.maxMemory) return "最小内存不能大于最大内存";
  return "";
};

const onSubmit = async () => {
  const msg = validate();
  error.value = msg;
  if (msg) return;

  submitting.value = true;
  try {
    const ok = await createMuServer({
      MSI: {
        name: form.value.name.trim(),
        desc: form.value.desc.trim(),
        version: form.value.version.trim(),
        type: form.value.type,
        env: form.value.env,
      },
      MSSC: {
        minMemory: form.value.minMemory,
        maxMemory: form.value.maxMemory,
        hasGui: form.value.hasGui,
        jvmFlags: form.value.jvmFlags.trim(),
        port: form.value.port,
      },
    });
    if (ok) {
      isOpen.value = false;
      reset();
    } else {
      error.value = "创建失败，具体原因看右上角提示";
    }
  } catch (e) {
    error.value = `创建失败：${String(e)}`;
  } finally {
    submitting.value = false;
  }
};
</script>

<template>
  <Dialog v-model:open="isOpen" @update:open="(v: boolean) => { if (v) reset(); }">
    <DialogTrigger as-child>
      <Button class="bg-green-600 hover:bg-green-700" size="sm">
        <Plus/>
        新建服务器
      </Button>
    </DialogTrigger>
    <DialogContent class="max-h-[85vh] overflow-y-auto">
      <DialogHeader>
        <DialogTitle>新建服务器</DialogTitle>
      </DialogHeader>

      <form class="flex flex-col gap-3" @submit.prevent="onSubmit">
        <div class="grid grid-cols-1 md:grid-cols-2 gap-3">
          <label class="flex flex-col gap-1 text-sm">
            <span class="text-muted-foreground">名称</span>
            <Input v-model="form.name" type="text" placeholder="例如 survival"/>
          </label>
          <label class="flex flex-col gap-1 text-sm">
            <span class="text-muted-foreground">描述</span>
            <Input v-model="form.desc" type="text" placeholder="可选"/>
          </label>
          <label class="flex flex-col gap-1 text-sm">
            <span class="text-muted-foreground">Minecraft 版本</span>
            <Input v-model="form.version" type="text" placeholder="例如 1.21.4"/>
          </label>
          <label class="flex flex-col gap-1 text-sm">
            <span class="text-muted-foreground">核心类型</span>
            <select v-model="form.type" class="h-9 rounded-md border bg-transparent px-2 text-sm">
              <option v-for="t in types" :key="t.ID" :value="t.ID">{{ t.NAME }}</option>
            </select>
          </label>
          <label class="flex flex-col gap-1 text-sm">
            <span class="text-muted-foreground">Java 环境</span>
            <select v-model="form.env" class="h-9 rounded-md border bg-transparent px-2 text-sm">
              <option v-for="e in envs" :key="e.EV_NAME" :value="e.EV_NAME">
                {{ e.EV_NAME }} ({{ e.EV_VER }})
              </option>
            </select>
          </label>
          <label class="flex flex-col gap-1 text-sm">
            <span class="text-muted-foreground">端口</span>
            <Input v-model.number="form.port" type="number" min="1" max="65535"/>
          </label>
          <label class="flex flex-col gap-1 text-sm">
            <span class="text-muted-foreground">最小内存 (MB)</span>
            <Input v-model.number="form.minMemory" type="number" min="1"/>
          </label>
          <label class="flex flex-col gap-1 text-sm">
            <span class="text-muted-foreground">最大内存 (MB)</span>
            <Input v-model.number="form.maxMemory" type="number" min="1"/>
          </label>
          <label class="flex flex-col gap-1 text-sm md:col-span-2">
            <span class="text-muted-foreground">JVM 参数</span>
            <Input v-model="form.jvmFlags" type="text" placeholder="可选，例如 -XX:+UseG1GC"/>
          </label>
        </div>

        <label class="flex items-center gap-2 text-sm">
          <input v-model="form.hasGui" type="checkbox"/>
          开启原生 GUI（一般不开）
        </label>

        <p v-if="error" class="text-sm text-red-600">{{ error }}</p>
      </form>

      <DialogFooter>
        <Button variant="outline" @click="isOpen = false">取消</Button>
        <Button class="bg-green-600 hover:bg-green-700" :disabled="submitting" @click="onSubmit">
          {{ submitting ? "创建中…" : "创建" }}
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>

<style scoped>

</style>
