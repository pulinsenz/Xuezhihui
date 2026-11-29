import { onActivated, onDeactivated, ref, watch } from 'vue'

export const isTaskActive = (task) => task?.status === 'PENDING' || task?.status === 'PROCESSING'

export function useTaskPolling(shouldPoll, refresh) {
  const active = ref(true)
  onActivated(() => { active.value = true })
  onDeactivated(() => { active.value = false })

  watch(() => active.value && shouldPoll(), (enabled, _, onCleanup) => {
    if (!enabled) return
    let timer
    let stopped = false
    const schedule = () => {
      timer = setTimeout(async () => {
        try {
          await refresh()
        } finally {
          if (!stopped) schedule()
        }
      }, 2000)
    }
    schedule()
    onCleanup(() => {
      stopped = true
      clearTimeout(timer)
    })
  }, { immediate: true })
}
