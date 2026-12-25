import axios from 'axios'
import { message } from 'ant-design-vue'

const TOKEN_KEY = 'itops_token'

export function getToken() {
  return localStorage.getItem(TOKEN_KEY) || ''
}

export function setToken(token: string) {
  if (token) localStorage.setItem(TOKEN_KEY, token)
  else localStorage.removeItem(TOKEN_KEY)
}

const http = axios.create({
  baseURL: '/api',
  timeout: 60000,
})

http.interceptors.request.use((config) => {
  const token = getToken()
  if (token) {
    config.headers = config.headers || {}
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

/** 登录失效统一跳登录页，并带上当前页面路径，重新登录后回到原页面 */
function toLogin() {
  if (location.hash.includes('/login')) return
  const current = location.hash.replace(/^#/, '') || '/dashboard'
  location.hash = `#/login?redirect=${encodeURIComponent(current)}`
}

// 统一解包：后端成功返回 {code:0,data}，这里直接把 data 返回给业务层
http.interceptors.response.use(
  (resp) => {
    // 文件下载等二进制响应直接返回
    if (resp.config.responseType === 'blob' || resp.config.responseType === 'arraybuffer') {
      return resp.data
    }
    const body = resp.data
    if (body && typeof body === 'object' && 'code' in body) {
      if (body.code === 0) return body.data
      if (body.code === 40100) {
        setToken('')
        toLogin()
      }
      message.error(body.message || '请求失败')
      return Promise.reject(new Error(body.message || '请求失败'))
    }
    return body
  },
  (error) => {
    const status = error.response?.status
    const body = error.response?.data
    // 网络错误/超时给中文可读提示，不把 axios 的英文原文直接抛给用户
    let msg = body?.message
    if (!msg) {
      if (error.code === 'ECONNABORTED') msg = '请求超时，请稍后重试'
      else if (!error.response) msg = '网络异常，请检查网络连接后重试'
      else msg = error.message || '请求失败'
    }
    if (status === 401) {
      setToken('')
      toLogin()
    }
    message.error(msg)
    return Promise.reject(error)
  }
)

export default http
