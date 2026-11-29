<template>
  <span
    class="vector-progress"
    :class="{ failed: task.status === 'FAILED' }"
    role="status"
  >{{ label }}</span>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({ task: { type: Object, required: true } })

const stages = {
  READING_DOCUMENT: '正在读取文档',
  CHUNKING: '正在切片',
  SAVING: '正在保存入库结果',
}

const label = computed(() => {
  const { status, stage, total } = props.task
  if (status === 'PENDING') return '等待切片'
  if (status === 'FAILED') return stage === 'SAVING' ? '入库结果待确认' : '切片或入库失败'
  if (stage === 'INDEXING') return Number.isInteger(total) ? `正在入库 · ${total} 个切片` : '正在入库'
  return stages[stage] || '正在处理文档'
})
</script>

<style scoped>
.vector-progress {
  color: var(--brand);
  font-size: var(--text-muted);
}

.vector-progress.failed {
  color: var(--t2);
}
</style>
