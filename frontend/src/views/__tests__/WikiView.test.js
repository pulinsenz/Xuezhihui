import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { flushPromises, mount, shallowMount } from '@vue/test-utils'
import { ElMessage, ElMessageBox } from 'element-plus'
import { createPinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import { generateWiki, getKnowledge, getWikiProgress, listDocs, listWikiPages } from '../../api/knowledge'
import MainLayout from '../../layouts/MainLayout.vue'
import WikiView from '../WikiView.vue'

vi.mock('../../api/knowledge', async (importOriginal) => ({
  ...await importOriginal(),
  generateWiki: vi.fn(),
  getKnowledge: vi.fn(),
  getWikiProgress: vi.fn(),
  listDocs: vi.fn(),
  listWikiPages: vi.fn(),
}))

const knowledgeId = '2126146296831619075'
const [overview, annual, sick, failed, training] = [
  '休假制度', '带薪年假细则', '病假', '事假', '培训假',
].map((title, index) => ({
  id: `212614629683161908${index}`,
  title,
  sortOrder: index + 1,
  status: index === 3 ? 'FAILED' : 'SUCCESS',
}))
const overviewContent = [
  '[**年假**](#wiki-page-2)和病假均须提交申请。病假需附证明。',
  '[事假](#wiki-page-4) [无效目标](#wiki-page-99) [休假制度](#wiki-page-1)',
  '`培训假`及[培训假说明](https://example.com/leave)。',
  '## 来源\n\n培训假',
].join('\n\n')

const wikiPages = [
  { ...overview, content: overviewContent },
  { ...annual, content: '详见休假制度。' },
  { ...sick, content: '提交证明后申请。' },
  { ...failed, content: '[病假](#wiki-page-3)' },
  { ...training, content: '[提交证明](#wiki-page-3) [申请病假](#wiki-page-3)' },
]

let wrapper

beforeEach(() => {
  vi.stubGlobal('ResizeObserver', class {
    observe() {}
    disconnect() {}
  })
  getKnowledge.mockResolvedValue({ name: '员工手册' })
  getWikiProgress.mockResolvedValue(null)
  listDocs.mockResolvedValue([])
  listWikiPages.mockResolvedValue(wikiPages)
})

afterEach(() => {
  wrapper?.unmount()
  vi.useRealTimers()
  vi.restoreAllMocks()
  vi.resetAllMocks()
  vi.unstubAllGlobals()
})

async function openWiki(url, embedded = false, renderStubDefaultSlot = false) {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/wiki', component: WikiView },
      { path: '/knowledge/:id/wiki', name: 'KnowledgeWiki', component: WikiView },
    ],
  })
  await router.push(url)
  wrapper = shallowMount(WikiView, {
    attachTo: document.body,
    props: embedded ? { knowledgeId } : {},
    global: { plugins: [router], directives: { loading: {} }, renderStubDefaultSlot },
  })
  await flushPromises()
  return router
}

it('重新打开 Wiki 时恢复生成进度，查询失败后继续更新并加载新章节', async () => {
  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
  getKnowledge.mockResolvedValue({ name: '员工手册', isOwner: true })
  listWikiPages.mockResolvedValueOnce([])
  getWikiProgress
    .mockResolvedValueOnce({ taskId: 'w1', status: 'PENDING' })
    .mockRejectedValueOnce(new Error('网络异常'))
    .mockResolvedValueOnce({ taskId: 'w1', status: 'PROCESSING', stage: 'WRITING', completed: 2, total: 4 })
    .mockResolvedValueOnce({ taskId: 'w1', status: 'SUCCESS' })

  await openWiki(`/knowledge/${knowledgeId}/wiki`)
  expect(wrapper.get('.wiki-progress').text()).toContain('等待生成 Wiki')
  await vi.advanceTimersByTimeAsync(2000)
  expect(wrapper.get('.wiki-progress').text()).toContain('暂时无法更新生成进度')
  await vi.advanceTimersByTimeAsync(2000)
  expect(wrapper.get('.wiki-progress').text()).toContain('已处理 2/4 个')
  await vi.advanceTimersByTimeAsync(2000)
  expect(wrapper.get('.wiki-progress').text()).toContain('Wiki 生成完成')
  expect(wrapper.get('h3').text()).toBe(overview.title)
  await vi.advanceTimersByTimeAsync(2000)
  expect(getWikiProgress).toHaveBeenCalledTimes(4)
})

it('首次点击立即禁用两个生成入口，重复点击只提交一次', async () => {
  getKnowledge.mockResolvedValue({ name: '员工手册', isOwner: true })
  listWikiPages.mockResolvedValue([])
  const success = vi.spyOn(ElMessage, 'success').mockImplementation(() => {})
  let resolveSubmission
  generateWiki.mockReturnValue(new Promise((resolve) => { resolveSubmission = resolve }))
  await openWiki(`/knowledge/${knowledgeId}/wiki`, false, true)
  const buttons = wrapper.findAllComponents({ name: 'ElButton' }).filter(button => button.classes('generate-btn'))
  expect(buttons).toHaveLength(2)

  buttons[0].vm.$emit('click')
  buttons[1].vm.$emit('click')
  await wrapper.vm.$nextTick()
  expect(generateWiki).toHaveBeenCalledExactlyOnceWith(knowledgeId)
  expect(buttons.every(button => button.props('loading'))).toBe(true)

  getWikiProgress.mockResolvedValue({ taskId: 'task-1', status: 'PENDING' })
  resolveSubmission('task-1')
  await flushPromises()
  expect(success).toHaveBeenCalledWith('AI wiki开始生成')
  expect(buttons.every(button => button.props('loading'))).toBe(true)
})

it('重新生成的确认期间禁用按钮，取消后恢复', async () => {
  getKnowledge.mockResolvedValue({ name: '员工手册', isOwner: true })
  let cancelConfirmation
  const confirm = vi.spyOn(ElMessageBox, 'confirm').mockReturnValue(
    new Promise((_, reject) => { cancelConfirmation = reject }),
  )
  await openWiki(`/knowledge/${knowledgeId}/wiki`)
  const button = wrapper.getComponent('.generate-btn')

  button.vm.$emit('click')
  button.vm.$emit('click')
  await wrapper.vm.$nextTick()
  expect(button.props('loading')).toBe(true)
  expect(confirm).toHaveBeenCalledTimes(1)
  expect(generateWiki).not.toHaveBeenCalled()

  cancelConfirmation('cancel')
  await flushPromises()
  expect(button.props('loading')).toBe(false)
})

it('重复提交被后端拦截后显示已有任务的进度', async () => {
  getKnowledge.mockResolvedValue({ name: '员工手册', isOwner: true })
  listWikiPages.mockResolvedValue([])
  const success = vi.spyOn(ElMessage, 'success').mockImplementation(() => {})
  generateWiki.mockRejectedValue({ response: { status: 409 } })
  await openWiki(`/knowledge/${knowledgeId}/wiki`)
  getWikiProgress.mockResolvedValue({ taskId: 'existing-task', status: 'PROCESSING' })

  const button = wrapper.getComponent('.generate-btn')
  button.vm.$emit('click')
  await flushPromises()

  expect(getWikiProgress).toHaveBeenCalledTimes(2)
  expect(button.props('loading')).toBe(true)
  expect(success).not.toHaveBeenCalled()
})

it('正文链接打开同库章节，兼容旧正文、改名和失效目标', async () => {
  const router = await openWiki('/wiki', true)
  const links = wrapper.findAll('.md-body a[data-wiki-page]')
  expect(links.map((link) => link.text())).toEqual(['年假', '病假'])
  expect(links[0].attributes('href')).toBe(`/knowledge/${knowledgeId}/wiki?page=${annual.id}`)
  expect(wrapper.get('.md-body').text()).toContain('事假 无效目标 休假制度')
  expect(wrapper.get('.md-body code').text()).toBe('培训假')
  expect(wrapper.get('.md-body a[href^="https:"]').text()).toBe('培训假说明')

  await links[0].get('strong').trigger('click')
  await flushPromises()
  expect(router.currentRoute.value.path).toBe('/wiki')
  expect(wrapper.get('h3').text()).toBe(annual.title)
  expect(wrapper.get('[aria-current="true"] .page-title').text()).toBe(annual.title)
  expect(document.activeElement).toBe(wrapper.get('h3').element)
  expect(wrapper.get('.md-body a[data-wiki-page]').text()).toBe(overview.title)
})

it('章节直达链接可直接打开，正文跳转写入浏览器历史', async () => {
  const router = await openWiki(`/knowledge/${knowledgeId}/wiki?page=${annual.id}`)
  expect(wrapper.get('h3').text()).toBe(annual.title)

  await wrapper.get('.md-body a[data-wiki-page]').trigger('click')
  await flushPromises()
  expect(router.currentRoute.value.query.page).toBe(overview.id)
  expect(wrapper.get('h3').text()).toBe(overview.title)

  router.back()
  await flushPromises()
  expect(wrapper.get('h3').text()).toBe(annual.title)
})

it('直接打开无出链章节时可通过反向链接跳回引用章节', async () => {
  const router = await openWiki(`/knowledge/${knowledgeId}/wiki?page=${sick.id}`)
  expect(wrapper.findAll('.md-body a')).toHaveLength(0)
  const links = wrapper.findAll('.wiki-backlinks a')
  expect(links.map((link) => link.text())).toEqual([overview.title, training.title])
  expect(links[0].attributes('href')).toBe(`/knowledge/${knowledgeId}/wiki?page=${overview.id}`)

  await links[0].trigger('click')
  await flushPromises()
  expect(router.currentRoute.value.query.page).toBe(overview.id)
  expect(wrapper.get('h3').text()).toBe(overview.title)
  expect(document.activeElement).toBe(wrapper.get('h3').element)
  expect(wrapper.findAll('.wiki-backlinks a').map((link) => link.text())).toEqual([annual.title])
})

it('切换不同知识库的直达链接时读取新知识库', async () => {
  const otherKnowledgeId = '2126146296831619076'
  const otherPage = { ...overview, id: '2126146296831619090', title: '差旅制度' }
  listWikiPages.mockResolvedValueOnce(wikiPages).mockResolvedValueOnce([otherPage])
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/knowledge/:id/wiki', name: 'KnowledgeWiki', component: WikiView }],
  })
  await router.push(`/knowledge/${knowledgeId}/wiki?page=${overview.id}`)
  wrapper = mount(MainLayout, {
    global: {
      plugins: [router, createPinia()],
      directives: { loading: {} },
    },
  })
  await flushPromises()
  expect(wrapper.get('.page-content h3').text()).toBe(overview.title)
  expect(wrapper.find('.wiki-backlinks').exists()).toBe(true)

  await router.push(`/knowledge/${otherKnowledgeId}/wiki?page=${otherPage.id}`)
  await flushPromises()
  expect(listWikiPages).toHaveBeenLastCalledWith(otherKnowledgeId, { includeContent: true })
  expect(wrapper.get('.page-content h3').text()).toBe(otherPage.title)
  expect(wrapper.find('.wiki-backlinks').exists()).toBe(false)
})

it('刷新后移除已取消的反向链接，忽略旧列表的迟到响应', async () => {
  await openWiki(`/knowledge/${knowledgeId}/wiki?page=${sick.id}`)
  const directory = wrapper.vm.directory
  let finishOldRefresh
  listWikiPages.mockReturnValueOnce(new Promise((resolve) => { finishOldRefresh = resolve }))
  const oldRefresh = directory.retry()
  listWikiPages.mockResolvedValueOnce([
    { ...overview, content: '已更新的总览。' },
    wikiPages[2],
    wikiPages[3],
  ])
  await directory.retry()
  finishOldRefresh(wikiPages)
  await oldRefresh
  expect(wrapper.get('h3').text()).toBe(sick.title)
  expect(wrapper.get('[aria-current="true"] .page-title').text()).toBe(sick.title)
  expect(wrapper.find('.wiki-backlinks').exists()).toBe(false)
})
