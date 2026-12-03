<script setup lang="ts">
import type { StepperSeparatorProps } from "reka-ui"
import type { HTMLAttributes } from "vue"
import { reactiveOmit } from "@vueuse/core"
import { StepperSeparator } from "reka-ui"
import { cn } from "@/lib/utils"

const props = defineProps<StepperSeparatorProps & { class?: HTMLAttributes["class"] }>()

const delegatedProps = reactiveOmit(props, "class")
</script>

<template>
  <StepperSeparator
    data-slot="stepper-separator"
    v-bind="delegatedProps"
    :class="cn('bg-border h-px flex-1 data-[state=completed]:bg-emerald-600', props.class)"
  />
</template>
