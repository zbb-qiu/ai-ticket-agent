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
        if (!location.hash.includes('/login')) location.hash = '#/login'
      }
      message.error(body.message || '请求失败')
      return Promise.reject(new Error(body.message || '请求失败'))
    }
    return body
  },
  (error) => {
    const status = error.response?.status
    const body = error.response?.data
    const msg = body?.message || error.message || '网络异常，请稍后重试'
    if (status === 401) {
      setToken('')
      if (!location.hash.includes('/login')) location.hash = '#/login'
    }
    message.error(msg)
    return Promise.reject(error)
  }
)

export default http
