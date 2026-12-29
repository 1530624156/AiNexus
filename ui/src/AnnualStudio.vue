<script setup lang="ts">
import { ref, computed } from 'vue'
import type { AnnualReport2026 } from './annualReportThemes'
import { annualPoster } from './annualPoster'
const props = defineProps<{ r: AnnualReport2026 }>()
defineEmits<{ close: [] }>()
const mode = ref(0),
  names = ['星穹全景', '极简数据卡', '勋章收藏']
const preview = computed(() => annualPoster(props.r, mode.value))
</script>
<template>
  <aside class="studio panel">
    <div class="row">
      <h3>海报工坊</h3>
      <button aria-label="关闭海报" @click="$emit('close')">×</button>
    </div>
    <nav class="lab-tabs">
      <button v-for="(name, i) in names" @click="mode = i" :class="{ gold: i === mode }">{{ name }}</button>
    </nav>
    <img :src="preview" :alt="names[mode]" /><a
      class="gold"
      :href="preview"
      :download="`AiNexus-2026-${names[mode]}.png`"
      >下载 PNG　↓</a
    >
  </aside>
</template>
