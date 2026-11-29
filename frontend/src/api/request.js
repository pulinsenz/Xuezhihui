import axios from 'axios'
import { ElMessage } from 'element-plus'

/**
 * axios 实例封装：
 * - 请求自动携带 Authorization: Bearer {token}
 * - 响应 code!==0 统一报错；40100 清除登录态并派发 auth:expired 事件
 *   （main.js 监听事件跳登录页，解耦请求层与路由层，避免循环依赖）
 */

// 登录失效提醒只弹一次：token 过期时页面常有多个并发请求，每个都返回 40100，
// 若不去重会叠出多个相同弹窗。闩锁在重新登录（auth store 的 setSession）后复位，
// 使下次过期仍能提醒。SSE 流不走 axios，见 ChatView 自行处理。
let authExpiredNotified = false

/** 复位登录失效提醒闩锁（登录/改密成功后调用） */
export function resetAuthExpiredNotice() {
  authExpiredNotified = false
}

const request = axios.create({
  baseURL: '/api',
  timeout: 30000,
})

request.interceptors.request.use((config) => {
  const token = localStorage.getItem('token')
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

request.interceptors.response.use(
  (response) => {
    const res = response.data
    // 二进制（文件下载）直接返回
    if (res instanceof Blob) {
      return res
    }
    if (res.code === 0) {
      return res.data
    }
    // 登录失效：清状态；提醒与事件仅在第一次触发（并发请求去重）
    if (res.code === 40100) {
      localStorage.removeItem('token')
      localStorage.removeItem('user')
      if (!authExpiredNotified) {
        authExpiredNotified = true
        ElMessage.error(res.message || '请重新登录')
        window.dispatchEvent(new Event('auth:expired'))
      }
    } else if (!response.config?.silent) {
      // grouping：仪表盘会并发多个请求，失败时相同内容的提示合并为一条（EP 内建去重展示）
      ElMessage.error({ message: res.message || '请求失败', grouping: true })
    }
    return Promise.reject(new Error(res.message || '请求失败'))
  },
  (error) => {
    if (!error.config?.silent) {
      ElMessage.error({ message: error.response?.data?.message || error.message || '网络异常', grouping: true })
    }
    return Promise.reject(error)
  }
)

export default request
