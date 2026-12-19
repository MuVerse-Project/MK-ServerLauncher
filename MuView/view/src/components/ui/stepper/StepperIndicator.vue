<script setup lang="ts">
import type { StepperIndicatorProps } from "reka-ui"
import type { HTMLAttributes } from "vue"
import { reactiveOmit } from "@vueuse/core"
import { StepperIndicator } from "reka-ui"
import { cn } from "@/lib/utils"

const props = defineProps<StepperIndicatorProps & { class?: HTMLAttributes["class"] }>()

const delegatedProps = reactiveOmit(props, "class")
</script>

<template>
  <StepperIndicator
    data-slot="stepper-indicator"
    v-bind="delegatedProps"
    :class="cn(
      'flex size-7 shrink-0 items-center justify-center rounded-full border text-xs font-medium',
      'data-[state=active]:bg-primary data-[state=active]:text-primary-foreground data-[state=active]:border-primary',
      'data-[state=completed]:bg-emerald-600 data-[state=completed]:text-white data-[state=completed]:border-emerald-600',
      'data-[state=inactive]:text-muted-foreground',
      props.class,
    )"
  >
    <slot />
  </StepperIndicator>
</template>
