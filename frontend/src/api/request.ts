import axios from 'axios'

/** 开发期走 Vite 代理 /api；单端口部署（/claimcheck/）时按当前页面目录拼 api 前缀 */
export function resolveBaseURL(): string {
  if (import.meta.env.DEV) return '/api'
  const p = window.location.pathname
  const dir = p.endsWith('/') ? p : p.replace(/[^/]*$/, '')
  return dir + 'api'
}

const http = axios.create({ baseURL: resolveBaseURL(), timeout: 120000 })

http.interceptors.response.use(
  (resp) => {
    const body: any = resp.data
    if (body && typeof body === 'object' && typeof body.code === 'number') {
      if (body.code === 0) return body.data
      return Promise.reject(new Error(body.msg || '请求失败'))
    }
    return body
  },
  (err) => {
    const msg = err?.response?.data?.msg || err?.message || '网络错误'
    return Promise.reject(new Error(msg))
  }
)

export default http as any
