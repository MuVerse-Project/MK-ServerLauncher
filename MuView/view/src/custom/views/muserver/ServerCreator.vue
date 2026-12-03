<script setup lang="ts">
import {
  Dialog,
  DialogContent,
  DialogFooter,
  DialogHeader,
  DialogTitle
} from "@shadcn/dialog";
import {Button} from "@shadcn/button";
import {Input} from "@shadcn/input";
import {Field, FieldError, FieldGroup, FieldLabel} from "@shadcn/field";
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue
} from "@shadcn/select";
import {Plus} from "@lucide/vue";
import {computed, ref, watch} from "vue";
import {useRouter} from "vue-router";
import {useI18n} from "vue-i18n";
import {Field as VeeField, useForm} from "vee-validate";
import {toTypedSchema} from "@vee-validate/zod";
import {z} from "zod";
import {
  createMuServer,
  fetchMuServerTypes,
  fetchMuServerVersions,
  type MuServerType
} from "@view/muserver/server.ts";
import {MuEnvList, refreshMuEnvList} from "@view/muenv/muenv.ts";

const {t} = useI18n()
const router = useRouter()

const isOpen = ref(false)
const submitting = ref(false)
const error = ref("")
const types = ref<MuServerType[]>([])
const envs = computed(() => MuEnvList.value)
const noEnv = computed(() => envs.value.length === 0)


const ServerSchema = z.object({
  name: z.string()
      .trim()
      .min(1, t("muserver.creator.validator.name.empty"))
      .max(32, t("muserver.creator.validator.name.long"))
      .regex(/^[^\\/:*?"<>|]+$/, t("muserver.creator.validator.name.illegal")),
  desc: z.string(),
  version: z.string().trim().min(1, t("muserver.creator.validator.version.empty")),
  type: z.string().min(1, t("muserver.creator.validator.type.empty")),
  env: z.string().min(1, t("muserver.creator.validator.env.empty")),
  port: z.coerce.number({invalid_type_error: t("muserver.creator.validator.port.range")})
      .int(t("muserver.creator.validator.port.range"))
      .min(1, t("muserver.creator.validator.port.range"))
      .max(65535, t("muserver.creator.validator.port.range")),
  minMemory: z.coerce.number({invalid_type_error: t("muserver.creator.validator.memory.positive")})
      .int(t("muserver.creator.validator.memory.positive"))
      .positive(t("muserver.creator.validator.memory.positive")),
  maxMemory: z.coerce.number({invalid_type_error: t("muserver.creator.validator.memory.positive")})
      .int(t("muserver.creator.validator.memory.positive"))
      .positive(t("muserver.creator.validator.memory.positive")),
  jvmFlags: z.string(),
  hasGui: z.boolean(),
}).refine((v) => v.minMemory <= v.maxMemory, {
  message: t("muserver.creator.validator.memory.order"),
  path: ["maxMemory"],
})

type ServerForm = z.infer<typeof ServerSchema>

const {handleSubmit, resetForm, values, setFieldValue} = useForm<ServerForm>({
  validationSchema: toTypedSchema(ServerSchema),
  initialValues: {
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
  },
})

/** 当前核心类型可用的 Minecraft 版本，选类型的动作一变就重新拉 */
const versions = ref<string[]>([])
const loadingVersions = ref(false)
let lastType = ""

const versionPlaceholder = computed(() => {
  if (types.value.length === 0) return t("muserver.creator.versionHint")
  if (loadingVersions.value) return t("muserver.creator.loadingVersions")
  if (versions.value.length === 0) return t("muserver.creator.noVersion")
  return t("muserver.creator.versionPlaceholder")
})

/** useForm 的 values 在不同版本里可能是 Ref 也可能是 reactive，取当前版本号时两边都兜一下 */
const currentVersion = (): string => {
  const box = values as unknown as { version?: string; value?: { version?: string } }
  return box.version ?? box.value?.version ?? ""
}

const loadVersions = async (typeId: string) => {
  if (!typeId) {
    versions.value = []
    return
  }
  loadingVersions.value = true
  try {
    const list = await fetchMuServerVersions(typeId)
    versions.value = list
    const keep = currentVersion()
    if (!list.includes(keep)) {
      setFieldValue("version", list[0] ?? "")
    }
  } catch {
    versions.value = []
  } finally {
    loadingVersions.value = false
  }
}

// 核心类型一变就把版本表换掉：版本是跟着核心走的，不能留上一个核心的选项
watch(values, (next) => {
  const typeId = (next as ServerForm | undefined)?.type ?? ""
  if (typeId === lastType) return
  lastType = typeId
  void loadVersions(typeId)
}, {deep: true, immediate: true})

/**
 * 每次打开都重新拉一遍核心类型与环境列表。
 *
 * 以前只在 onMounted 拉一次，弹窗关掉再开还是旧数据——刚在环境页导入的 Java 环境看不见。
 * 顺手处理两件事：列表空了就把选中项补成第一项；选中的已经被删掉就回落。
 */
const loadOptions = async () => {
  const [fetchedTypes] = await Promise.all([
    fetchMuServerTypes(),
    refreshMuEnvList(),
  ])
  types.value = fetchedTypes

  const current = values
  if (!current.type && types.value.length > 0) {
    setFieldValue("type", types.value[0].ID)
  } else if (current.type && !types.value.some((item) => item.ID === current.type)) {
    setFieldValue("type", types.value[0]?.ID ?? "")
  }

  if (!current.env && envs.value.length > 0) {
    setFieldValue("env", envs.value[0].EV_NAME)
  } else if (current.env && !envs.value.some((item) => item.EV_NAME === current.env)) {
    setFieldValue("env", envs.value[0]?.EV_NAME ?? "")
  }
}

const opening = ref(false)

/**
 * 先把核心类型与环境拉回来，再开窗。
 *
 * 以前是「开了窗再去拉」，第一次打开时列表还是空的，会先闪一条「没有可用 Java 环境」，
 * 等请求回来才消失——看着就像环境丢了。
 */
const openDialog = async () => {
  if (opening.value) return
  opening.value = true
  error.value = ""
  try {
    await loadOptions()
  } finally {
    opening.value = false
  }
  isOpen.value = true
}

const goEnv = () => {
  isOpen.value = false
  router.push("/env")
}

const onSubmit = handleSubmit(async (v) => {
  error.value = ""
  submitting.value = true
  try {
    const ok = await createMuServer({
      MSI: {
        name: v.name.trim(),
        desc: v.desc.trim(),
        version: v.version.trim(),
        type: v.type,
        env: v.env,
      },
      MSSC: {
        minMemory: v.minMemory,
        maxMemory: v.maxMemory,
        hasGui: v.hasGui,
        jvmFlags: v.jvmFlags.trim(),
        port: v.port,
      },
    })
    if (ok) {
      isOpen.value = false
      resetForm()
    } else {
      error.value = t("muserver.creator.failed")
    }
  } catch (e) {
    error.value = `${t("muserver.creator.failed")}: ${String(e)}`
  } finally {
    submitting.value = false
  }
})
</script>

<template>
  <Dialog v-model:open="isOpen">
    <Button class="bg-green-600 hover:bg-green-700" size="sm" :disabled="opening" @click="openDialog">
      <Plus/>
      {{ t("muserver.creator.button") }}
    </Button>
    <DialogContent class="max-h-[85vh] overflow-y-auto">
      <DialogHeader>
        <DialogTitle>{{ t("muserver.creator.title") }}</DialogTitle>
      </DialogHeader>

      <div
          v-if="noEnv"
          class="flex flex-col gap-2 rounded-md border border-amber-500/40 bg-amber-500/10 p-3 text-sm"
      >
        <span>{{ t("muserver.creator.noEnv") }}</span>
        <Button class="w-fit" size="sm" variant="outline" @click="goEnv">
          {{ t("muserver.creator.goEnv") }}
        </Button>
      </div>

      <form id="server-form" class="flex flex-col gap-3" @submit="onSubmit">
        <FieldGroup>
          <div class="grid grid-cols-1 md:grid-cols-2 gap-3">
            <VeeField v-slot="{componentField, errors}" name="name" validateOnChange>
              <Field :data-invalid="!!errors.length">
                <FieldLabel for="ms_name">{{ t("muserver.creator.name") }}</FieldLabel>
                <Input
                    id="ms_name"
                    type="text"
                    :placeholder="t('muserver.creator.namePlaceholder')"
                    :aria-invalid="!!errors.length"
                    v-bind="componentField"
                />
                <FieldError v-if="errors.length" :errors="errors"/>
              </Field>
            </VeeField>

            <VeeField v-slot="{componentField}" name="desc">
              <Field>
                <FieldLabel for="ms_desc">
                  {{ t("muserver.creator.desc") }}
                  <span class="text-xs text-muted-foreground">({{ t("muserver.creator.optional") }})</span>
                </FieldLabel>
                <Input id="ms_desc" type="text" v-bind="componentField"/>
              </Field>
            </VeeField>

            <VeeField v-slot="{componentField, errors}" name="version" validateOnChange>
              <Field :data-invalid="!!errors.length">
                <FieldLabel for="ms_version">{{ t("muserver.creator.version") }}</FieldLabel>
                <Select v-bind="componentField" :disabled="loadingVersions || versions.length === 0">
                  <SelectTrigger id="ms_version" class="w-full" :aria-invalid="!!errors.length">
                    <SelectValue :placeholder="versionPlaceholder"/>
                  </SelectTrigger>
                  <SelectContent>
                    <SelectItem v-for="ver in versions" :key="ver" :value="ver">{{ ver }}</SelectItem>
                  </SelectContent>
                </Select>
                <FieldError v-if="errors.length" :errors="errors"/>
              </Field>
            </VeeField>

            <VeeField v-slot="{componentField, errors}" name="type" validateOnChange>
              <Field :data-invalid="!!errors.length">
                <FieldLabel for="ms_type">{{ t("muserver.creator.type") }}</FieldLabel>
                <Select v-bind="componentField">
                  <SelectTrigger id="ms_type" class="w-full" :aria-invalid="!!errors.length">
                    <SelectValue :placeholder="t('muserver.creator.noType')"/>
                  </SelectTrigger>
                  <SelectContent>
                    <SelectItem v-for="item in types" :key="item.ID" :value="item.ID">
                      {{ item.NAME }}
                    </SelectItem>
                  </SelectContent>
                </Select>
                <FieldError v-if="errors.length" :errors="errors"/>
              </Field>
            </VeeField>

            <VeeField v-slot="{componentField, errors}" name="env" validateOnChange>
              <Field :data-invalid="!!errors.length">
                <FieldLabel for="ms_env">{{ t("muserver.creator.env") }}</FieldLabel>
                <Select v-bind="componentField">
                  <SelectTrigger id="ms_env" class="w-full" :aria-invalid="!!errors.length">
                    <SelectValue :placeholder="t('muserver.creator.noEnv')"/>
                  </SelectTrigger>
                  <SelectContent>
                    <SelectItem v-for="item in envs" :key="item.EV_NAME" :value="item.EV_NAME">
                      {{ item.EV_NAME }} ({{ item.EV_VER }})
                    </SelectItem>
                  </SelectContent>
                </Select>
                <FieldError v-if="errors.length" :errors="errors"/>
              </Field>
            </VeeField>

            <VeeField v-slot="{componentField, errors}" name="port" validateOnChange>
              <Field :data-invalid="!!errors.length">
                <FieldLabel for="ms_port">{{ t("muserver.creator.port") }}</FieldLabel>
                <Input
                    id="ms_port"
                    type="number"
                    min="1"
                    max="65535"
                    :aria-invalid="!!errors.length"
                    v-bind="componentField"
                />
                <FieldError v-if="errors.length" :errors="errors"/>
              </Field>
            </VeeField>

            <VeeField v-slot="{componentField, errors}" name="minMemory" validateOnChange>
              <Field :data-invalid="!!errors.length">
                <FieldLabel for="ms_min_mem">{{ t("muserver.creator.minMemory") }}</FieldLabel>
                <Input
                    id="ms_min_mem"
                    type="number"
                    min="1"
                    :aria-invalid="!!errors.length"
                    v-bind="componentField"
                />
                <FieldError v-if="errors.length" :errors="errors"/>
              </Field>
            </VeeField>

            <VeeField v-slot="{componentField, errors}" name="maxMemory" validateOnChange>
              <Field :data-invalid="!!errors.length">
                <FieldLabel for="ms_max_mem">{{ t("muserver.creator.maxMemory") }}</FieldLabel>
                <Input
                    id="ms_max_mem"
                    type="number"
                    min="1"
                    :aria-invalid="!!errors.length"
                    v-bind="componentField"
                />
                <FieldError v-if="errors.length" :errors="errors"/>
              </Field>
            </VeeField>

            <VeeField v-slot="{componentField}" name="jvmFlags">
              <Field class="md:col-span-2">
                <FieldLabel for="ms_jvm">
                  {{ t("muserver.creator.jvmFlags") }}
                  <span class="text-xs text-muted-foreground">({{ t("muserver.creator.optional") }})</span>
                </FieldLabel>
                <Input
                    id="ms_jvm"
                    type="text"
                    :placeholder="t('muserver.creator.jvmFlagsPlaceholder')"
                    v-bind="componentField"
                />
              </Field>
            </VeeField>
          </div>

          <VeeField v-slot="{field}" name="hasGui">
            <label class="flex items-center gap-2 text-sm">
              <input
                  type="checkbox"
                  :checked="field.checked"
                  @change="field.onChange"
              />
              {{ t("muserver.creator.hasGui") }}
            </label>
          </VeeField>
        </FieldGroup>

        <p v-if="error" class="text-sm text-red-600">{{ error }}</p>
      </form>

      <DialogFooter>
        <Button variant="outline" @click="isOpen = false">{{ t("muserver.creator.cancel") }}</Button>
        <Button
            class="bg-green-600 hover:bg-green-700"
            type="submit"
            form="server-form"
            :disabled="submitting || noEnv"
        >
          {{ submitting ? t("muserver.creator.submitting") : t("muserver.creator.submit") }}
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>

<style scoped>

</style>
