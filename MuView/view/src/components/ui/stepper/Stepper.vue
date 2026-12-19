<script setup lang="ts">
import type { StepperRootProps } from "reka-ui"
import type { HTMLAttributes } from "vue"
import { reactiveOmit } from "@vueuse/core"
import { StepperRoot } from "reka-ui"
import { cn } from "@/lib/utils"

const props = withDefaults(
  defineProps<StepperRootProps & { class?: HTMLAttributes["class"] }>(),
  { orientation: "horizontal" },
)

const delegatedProps = reactiveOmit(props, "class")
</script>

<template>
  <StepperRoot
    v-slot="slotProps"
    data-slot="stepper"
    v-bind="delegatedProps"
    :class="cn('flex gap-2', props.class)"
  >
    <slot v-bind="slotProps" />
  </StepperRoot>
</template>
