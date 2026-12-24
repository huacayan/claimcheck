import http, { resolveBaseURL } from './request'

export const api: any = {
  stats: () => http.get('/stats/overview'),
  projects: () => http.get('/projects'),
  project: (id: number) => http.get(`/projects/${id}`),
  createProject: (payload: any) => http.post('/projects', payload),
  updateProject: (id: number, payload: any) => http.put(`/projects/${id}`, payload),
  deleteProject: (id: number) => http.delete(`/projects/${id}`),
  runProject: (id: number) => http.post(`/projects/${id}/run`),
  runs: (projectId: number) => http.get('/runs', { params: { projectId } }),
  runDetail: (id: number) => http.get(`/runs/${id}`),
  compare: (id: number) => http.get(`/runs/${id}/compare`),
  // 导出走浏览器直接下载（后端带 Content-Disposition），不进 axios 拦截器
  exportUrl: (id: number, fmt: 'html' | 'json') => `${resolveBaseURL()}/runs/${id}/export?format=${fmt}`,
  setBaseline: (id: number) => http.post(`/runs/${id}/baseline`),
  deleteRun: (id: number) => http.delete(`/runs/${id}`),
  adjudicate: (claimId: number, decision: string, note: string) =>
    http.post(`/claims/${claimId}/adjudicate`, { decision, note }),
  removeAdjudication: (claimId: number, adjId: number) => http.delete(`/claims/${claimId}/adjudications/${adjId}`),
  fsDirs: (path: string) => http.get('/fs/dirs', { params: { path } }),
  fsInspect: (path: string) => http.get('/fs/inspect', { params: { path } }),
  fsPick: (initialPath: string) => http.post('/fs/pick', { initialPath }, { timeout: 0 })
}
