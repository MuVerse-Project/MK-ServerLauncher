<script setup lang="ts">
import type { StepperTriggerProps } from "reka-ui"
import type { HTMLAttributes } from "vue"
import { reactiveOmit } from "@vueuse/core"
import { StepperTrigger } from "reka-ui"
import { cn } from "@/lib/utils"

const props = defineProps<StepperTriggerProps & { class?: HTMLAttributes["class"] }>()

const delegatedProps = reactiveOmit(props, "class")
</script>

<template>
  <StepperTrigger
    data-slot="stepper-trigger"
    v-bind="delegatedProps"
    :class="cn('flex items-center gap-2 outline-none', props.class)"
  >
    <slot />
  </StepperTrigger>
</template>
