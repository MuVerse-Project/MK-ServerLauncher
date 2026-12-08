<script setup lang="ts">
import type { ScrollAreaRootProps } from "reka-ui"
import type { HTMLAttributes } from "vue"
import { reactiveOmit } from "@vueuse/core"
import { ref } from "vue"
import { cn } from "@/lib/utils"
import {
  ScrollAreaCorner,
  ScrollAreaRoot,
  ScrollAreaViewport,
} from "reka-ui"
import ScrollBar from "./ScrollBar.vue"

const props = defineProps<ScrollAreaRootProps & { class?: HTMLAttributes["class"] }>()

const delegatedProps = reactiveOmit(props, "class")

/**
 * 真正的滚动容器。
 *
 * reka-ui 的 ScrollArea 在根节点里插了一个 viewport div，滚动发生在那儿，
 * 不是根节点；外面拿到组件引用也滚不动。这里把 viewport 元素暴露出去，
 * 父组件才能做「跟随到底」。
 */
const viewport = ref<HTMLElement | null>(null)
defineExpose({ viewport })
</script>

<template>
  <ScrollAreaRoot
    data-slot="scroll-area"
    v-bind="delegatedProps"
    :class="cn('relative h-full w-full overflow-hidden', props.class)"
  >
    <ScrollAreaViewport
      ref="viewport"
      data-slot="scroll-area-viewport"
      class="focus-visible:ring-ring/50 size-full overflow-y-auto [scrollbar-width:none] rounded-[inherit] transition-[color,box-shadow] outline-none focus-visible:ring-3 focus-visible:outline-1 [&::-webkit-scrollbar]:hidden"
    >
      <slot />
    </ScrollAreaViewport>
    <ScrollBar />
    <ScrollAreaCorner />
  </ScrollAreaRoot>
</template>
