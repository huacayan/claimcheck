<template>
  <div class="page">
    <div class="hero">
      <div>
        <h1 class="hero-title">核验项目</h1>
        <p class="hero-sub">把文档里的声明拿去和仓库、数据库对质：属实的放行，编出来的标红，查不了的标存疑。</p>
      </div>
      <el-button type="primary" size="large" @click="openCreate">新建项目</el-button>
    </div>

    <div class="stat-row" v-if="stats">
      <div class="stat-card"><div class="stat-num">{{ stats.projects }}</div><div class="stat-label">项目</div></div>
      <div class="stat-card"><div class="stat-num">{{ stats.runs }}</div><div class="stat-label">核验次数</div></div>
      <div class="stat-card"><div class="stat-num">{{ stats.claims }}</div><div class="stat-label">声明总数</div></div>
      <div class="stat-card green"><div class="stat-num">{{ stats.confirmed }}</div><div class="stat-label">证实</div></div>
      <div class="stat-card red"><div class="stat-num">{{ stats.refuted }}</div><div class="stat-label">证伪</div></div>
      <div class="stat-card amber"><div class="stat-num">{{ stats.unsure }}</div><div class="stat-label">存疑</div></div>
    </div>

    <div class="toolbar">
      <el-input
        v-model="keyword"
        placeholder="搜索项目名 / 仓库路径 / 文档路径"
        clearable
        style="max-width: 320px"
      />
      <el-select v-model="stateFilter" style="width: 140px">
        <el-option label="全部项目" value="ALL" />
        <el-option label="最近核验有证伪" value="REFUTED" />
        <el-option label="还没核验过" value="NEVER" />
      </el-select>
      <span class="toolbar-count" v-if="keyword || stateFilter !== 'ALL'">{{ filtered.length }} / {{ projects.length }}</span>
      <span class="spacer"></span>
    </div>

    <div v-loading="loading" class="project-list">
      <div v-if="!projects.length && !loading" class="empty">
        <p>还没有项目。新建一个，填上本地仓库路径和要核验的文档，点「运行核验」就能出报告。</p>
      </div>
      <div v-else-if="!filtered.length && !loading" class="empty">
        <p>没有匹配的项目。</p>
        <el-button size="small" @click="clearFilter">清除筛选</el-button>
      </div>
      <div v-for="p in filtered" :key="p.projectId" class="project-card">
        <div class="project-main">
          <div class="project-title-row">
            <h3 class="project-name">{{ p.name }}</h3>
            <span v-if="p.hasDb" class="chip chip-blue">已配数据库</span>
            <span v-if="p.baselineRunId" class="chip">基线 #{{ p.baselineRunId }}</span>
          </div>
          <div class="project-path mono">{{ p.repoPath }}</div>
          <div class="project-meta">文档 <span class="mono">{{ p.docPath }}</span></div>
          <div v-if="p.lastRun" class="last-run">
            <span class="meta-label">最近核验 #{{ p.lastRun.runId }} · {{ p.lastRun.createdAt }}</span>
            <span class="v-dot v-green">证实 {{ p.lastRun.confirmed }}</span>
            <span class="v-dot v-red">证伪 {{ p.lastRun.refuted }}</span>
            <span class="v-dot v-amber">存疑 {{ p.lastRun.unsure }}</span>
          </div>
          <div v-else class="last-run muted">还没有核验记录</div>
        </div>
        <div class="project-actions">
          <el-button type="primary" :loading="runningId === p.projectId" @click="run(p)">运行核验</el-button>
          <el-button v-if="p.lastRun" text @click="$router.push(`/runs/${p.lastRun.runId}`)">最近报告</el-button>
          <el-button text @click="openEdit(p)">编辑</el-button>
          <el-button text type="danger" @click="remove(p)">删除</el-button>
        </div>
      </div>
    </div>

    <el-dialog v-model="dialogVisible" :title="editing ? '编辑项目' : '新建项目'" width="580px">
      <el-form label-position="top">
        <el-form-item label="项目名称">
          <el-input v-model="form.name" placeholder="例如：TNR 流浪猫救助档案" />
        </el-form-item>
        <el-form-item label="仓库路径（本机绝对路径）">
          <el-input v-model="form.repoPath" placeholder="C:\Users\...\tnr-system">
            <template #append>
              <el-button :loading="picking" @click="pickNative">选择文件夹…</el-button>
            </template>
          </el-input>
        </el-form-item>
        <el-form-item label="文档相对路径">
          <el-input v-model="form.docPath" placeholder="README.md（多份用逗号隔开：README.md, AGENTS.md, docs/design.md）" />
          <div class="form-hint">可写多份文档，用逗号 / 顿号 / 分号 / 换行隔开；多文档时声明的 key 会带上文档前缀。</div>
        </el-form-item>
        <div class="form-section-title">数据库核对（可选）</div>
        <el-form-item label="JDBC URL">
          <el-input v-model="form.dbUrl" placeholder="jdbc:mysql://localhost:3306/tnr_db?..." />
        </el-form-item>
        <el-row :gutter="12">
          <el-col :span="10">
            <el-form-item label="用户名"><el-input v-model="form.dbUser" /></el-form-item>
          </el-col>
          <el-col :span="14">
            <el-form-item label="密码">
              <el-input v-model="form.dbPassword" type="password" show-password :placeholder="editing ? '留空表示不修改' : '本地数据库密码'" />
            </el-form-item>
          </el-col>
        </el-row>
        <p class="hint">只用于核对文档里「N 条事件」「N 个账号」这类记录数声明；密码只存在本机 MySQL，不写进仓库。</p>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="pickerVisible" title="选择文件夹" width="580px" append-to-body>
      <div class="picker-bar">
        <el-button size="small" :disabled="!pickState.parent" @click="goUp">上级</el-button>
        <el-button size="small" @click="loadDirs('')">磁盘</el-button>
        <span class="mono picker-path">{{ pickState.path || '此电脑' }}</span>
      </div>
      <div class="picker-list" v-loading="pickState.loading">
        <div v-for="d in pickState.dirs" :key="d.path" class="picker-item" @click="enterDir(d)">
          <span class="picker-folder">▸</span>
          <span class="picker-name">{{ d.name }}</span>
        </div>
        <div v-if="!pickState.loading && !pickState.dirs.length" class="hint">这里没有子文件夹</div>
      </div>
      <template #footer>
        <span class="hint picker-hint">点一行进入文件夹，确认后回填路径</span>
        <el-button @click="pickerVisible = false">取消</el-button>
        <el-button type="primary" :disabled="!pickState.path" @click="chooseCurrent">选择当前文件夹</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api } from '../api'

const router = useRouter()
const loading = ref(false)
const projects = ref<any[]>([])
const stats = ref<any>(null)

// 项目多了以后按名字 / 路径 / 文档找，也可按「有证伪」「还没核验」筛
const keyword = ref('')
const stateFilter = ref('ALL')
const filtered = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  return projects.value.filter((p) => {
    if (stateFilter.value === 'REFUTED' && !(p.lastRun && p.lastRun.refuted > 0)) return false
    if (stateFilter.value === 'NEVER' && p.lastRun) return false
    if (!kw) return true
    return [p.name, p.repoPath, p.docPath].some((v) => String(v ?? '').toLowerCase().includes(kw))
  })
})
function clearFilter() {
  keyword.value = ''
  stateFilter.value = 'ALL'
}

const dialogVisible = ref(false)
const editing = ref<any>(null)
const saving = ref(false)
const runningId = ref<number | null>(null)
const form = reactive({
  name: '',
  repoPath: '',
  docPath: 'README.md',
  dbUrl: '',
  dbUser: '',
  dbPassword: ''
})

async function load() {
  loading.value = true
  try {
    const [p, s] = await Promise.all([api.projects(), api.stats()])
    projects.value = p || []
    stats.value = s
  } catch (e: any) {
    ElMessage.error(e.message || '加载失败')
  } finally {
    loading.value = false
  }
}

function openCreate() {
  editing.value = null
  Object.assign(form, { name: '', repoPath: '', docPath: 'README.md', dbUrl: '', dbUser: '', dbPassword: '' })
  dialogVisible.value = true
}

function openEdit(p: any) {
  editing.value = p
  Object.assign(form, {
    name: p.name,
    repoPath: p.repoPath,
    docPath: p.docPath || 'README.md',
    dbUrl: p.dbUrl || '',
    dbUser: p.dbUser || '',
    dbPassword: ''
  })
  dialogVisible.value = true
}

async function save() {
  if (!form.name.trim()) { ElMessage.warning('请填写项目名称'); return }
  if (!form.repoPath.trim()) { ElMessage.warning('请填写仓库路径'); return }
  saving.value = true
  try {
    if (editing.value) await api.updateProject(editing.value.projectId, { ...form })
    else await api.createProject({ ...form })
    dialogVisible.value = false
    ElMessage.success('已保存')
    await load()
  } catch (e: any) {
    ElMessage.error(e.message || '保存失败')
  } finally {
    saving.value = false
  }
}

async function run(p: any) {
  runningId.value = p.projectId
  try {
    const r = await api.runProject(p.projectId)
    router.push(`/runs/${r.runId}`)
  } catch (e: any) {
    ElMessage.error(e.message || '核验失败')
  } finally {
    runningId.value = null
  }
}

async function remove(p: any) {
  try {
    await ElMessageBox.confirm(
      `删除项目「${p.name}」会一并删除它的全部核验记录与裁决，确定吗？`,
      '删除项目',
      { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' }
    )
    await api.deleteProject(p.projectId)
    ElMessage.success('已删除')
    await load()
  } catch (e: any) {
    if (e !== 'cancel' && e !== 'close') ElMessage.error(e.message || '删除失败')
  }
}

onMounted(load)

// ---------- 选择文件夹 ----------
// 主路径：调后端弹 Windows 系统文件夹选择框（返回绝对路径）；
// 弹不出来（后端不在交互桌面会话、非 Windows）时退回下面的网页内目录浏览弹窗。
const pickerVisible = ref(false)
const picking = ref(false)
const pickState = reactive({ path: '', parent: '', dirs: [] as any[], loading: false })

async function pickNative() {
  picking.value = true
  try {
    const r = await api.fsPick(form.repoPath || '')
    if (r && r.path) {
      form.repoPath = r.path
      applyRepoInfo(r.repo)
    }
  } catch (e: any) {
    ElMessage.warning('系统对话框没弹出来，已改用网页内目录浏览')
    openPicker()
  } finally {
    picking.value = false
  }
}

/** 把后端识别出的仓库信息回填到表单；识别不到的字段保持原样。 */
function applyRepoInfo(repo: any) {
  if (!repo || !repo.ok) return
  const filled: string[] = []
  if (repo.name) {
    form.name = repo.name
    filled.push('项目名称')
  }
  if (repo.docPath) {
    form.docPath = repo.docPath
    filled.push('文档路径')
  }
  if (repo.dbUrl) {
    form.dbUrl = repo.dbUrl
    if (repo.dbUser) form.dbUser = repo.dbUser
    if (repo.dbPassword) form.dbPassword = repo.dbPassword
    filled.push('数据库连接')
  }
  if (filled.length) {
    ElMessage.success('已自动识别并填写：' + filled.join('、'))
  }
  if (repo.tech && repo.tech.length) {
    ElMessage.info('检测到技术栈：' + repo.tech.join(' / '))
  }
}

async function loadDirs(p: string) {
  pickState.loading = true
  try {
    const r = await api.fsDirs(p || '')
    pickState.path = r.path || ''
    pickState.parent = r.parent || ''
    pickState.dirs = r.dirs || []
  } catch (e: any) {
    ElMessage.error(e.message || '读取目录失败')
    if (p) await loadDirs('')
  } finally {
    pickState.loading = false
  }
}

function openPicker() {
  pickerVisible.value = true
  loadDirs(form.repoPath || '')
}
function enterDir(d: any) {
  loadDirs(d.path)
}
function goUp() {
  if (pickState.parent) loadDirs(pickState.parent)
}
function chooseCurrent() {
  if (!pickState.path) { ElMessage.warning('请先进入一个文件夹'); return }
  form.repoPath = pickState.path
  pickerVisible.value = false
  // 网页内目录浏览这条兜底路径也要自动识别
  api.fsInspect(pickState.path).then(applyRepoInfo).catch(() => { })
}
</script>

<style scoped>
.toolbar { display: flex; align-items: center; gap: 10px; margin: 2px 0 12px; flex-wrap: wrap; }
.toolbar-count { color: var(--muted); font-size: 12px; }
</style>
