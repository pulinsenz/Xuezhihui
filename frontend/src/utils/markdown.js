import { Marked } from 'marked'
import DOMPurify from 'dompurify'

/**
 * 对话流专用 Markdown 渲染：LLM 输出 → 安全 HTML。
 * 与 WikiView 的默认配置不同：聊天需要 breaks（单换行即换行），
 * 故独立实例，不复用全局 marked 配置。
 */
const md = new Marked({ breaks: true, gfm: true })

// 叶子文本节点里高亮引用编号 [n]；带内嵌 tokens（加粗/斜体等）返回 false 走默认递归，
// 内层叶子仍会经过本 renderer，引用高亮不丢；代码块/行内代码走独立 renderer，不受影响
md.use({
  renderer: {
    text(token) {
      if (token.tokens?.length) return false
      return String(token.text ?? '').replace(
        /\[(\d+(?:\s*[,，、;；]\s*\d+)*)\]/g,
        (_, numbers) => numbers.replace(/\d+/g, (no) => `<span class="cite">[${no}]</span>`),
      )
    },
  },
})

// 外部链接新窗口打开，避免点开资料链接时冲走应用（对全站 sanitize 生效）
DOMPurify.addHook('afterSanitizeAttributes', (node) => {
  if (node.tagName === 'A' && node.getAttribute('href')?.startsWith('http')) {
    node.setAttribute('target', '_blank')
    node.setAttribute('rel', 'noopener noreferrer')
  }
})

export function renderMarkdown(text, wikiLinks) {
  const html = md.parse(text || '', { async: false })
  const options = { FORBID_ATTR: ['data-wiki-citation'] }
  if (!wikiLinks?.size) return DOMPurify.sanitize(html, options)

  const body = DOMPurify.sanitize(html, { ...options, RETURN_DOM: true })
  for (const marker of body.querySelectorAll('span.cite')) {
    const no = marker.textContent.match(/^\[(\d+)\]$/)?.[1]
    const link = wikiLinks.get(no)
    if (!link || marker.closest('a, code, pre, svg, math')) continue

    const anchor = body.ownerDocument.createElement('a')
    anchor.className = 'cite'
    anchor.href = link.href
    anchor.dataset.wikiCitation = no
    anchor.setAttribute('aria-label', `引用 ${no}，打开 Wiki「${link.title}」`)
    anchor.textContent = marker.textContent
    marker.replaceWith(anchor)
  }
  return body.innerHTML
}
