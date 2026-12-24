<template>
  <div class="page" v-if="run">
    <div class="crumb">
      <el-button text @click="$router.push('/projects')">← 项目列表</el-button>
    </div>

    <div class="run-head">
      <div>
        <h1>{{ run.projectName }}</h1>
        <div class="run-meta">
          <span class="mono">{{ run.docPath }}</span>
          <span>·</span>
          <span>核验 #{{ run.runId }}</span>
          <span>·</span>
          <span>{{ run.createdAt }}</span>
          <span>·</span>
          <span>用时 {{ run.durationMs }} ms</span>
          <span>·</span>
          <span>文档 {{ run.docChars }} 字符</span>
          <span v-if="run.isBaseline" class="chip chip-blue">当前基线</span>
        </div>
      </div>
      <div class="run-actions">
        <el-button :loading="rerunning" @click="rerun">重新核验</el-button>
        <el-button v-if="!run.isBaseline" :loading="baselining" @click="setBaseline">设为基线</el-button>
        <el-button v-if="!run.isBaseline" text type="danger" @click="removeRun">删除记录</el-button>
      </div>
    </div>

    <div class="report-top">
      <div class="cards">
        <div class="report-card total"><div class="num">{{ run.total }}</div><div class="lbl">声明总数</div></div>
        <div class="report-card green"><div class="num">{{ run.confirmed }}</div><div class="lbl">证实</div></div>
        <div class="report-card red"><div class="num">{{ run.refuted }}</div><div class="lbl">证伪</div></div>
        <div class="report-card amber"><div class="num">{{ run.unsure }}</div><div class="lbl">存疑</div></div>
      </div>
      <div class="chart-box"><div ref="chartEl" class="chart"></div></div>
    </div>

    <!-- 覆盖度：声明数 / 千字；低覆盖时直接把写法建议写出来（外部项目没有本仓库的文档也能照着改） -->
    <div class="coverage" v-if="density !== null" :class="'cov-' + coverageLevel">
      <span class="cov-num">覆盖度 {{ density }} 条/千字</span>
      <span class="cov-detail">
        {{ claims.length }} 条可核验声明 / {{ (run.docChars / 1000).toFixed(1) }} 千字
      </span>
      <template v-if="coverageLevel !== 'ok'">
        <span :class="coverageLevel === 'low' ? 'cov-warn' : 'cov-thin'">
          {{ coverageLevel === 'low'
            ? '可核验声明很少，没有证伪不代表文档没问题。把硬事实写具体一点：'
            : '可核验声明偏少，建议把硬事实写具体：' }}
          写具体数字（如 4 张表、17 个接口、68 个 jar、15 条记录）、文件名写完整（带扩展名）、
          版本写主版本（如 Vue 3、Servlet 6、MySQL 8）、目录树用标准 ├── 缩进、命令写全（如 npm run dev）
        </span>
        <el-button link type="primary" size="small" @click="helpVisible = true">写法建议</el-button>
      </template>
    </div>

    <!-- 基线对比 -->
    <div class="compare-panel" v-if="compare">
      <div class="compare-head" v-if="compare.status === 'OK'">
        <span>相对基线 #{{ compare.baselineRunId }}</span>
        <span class="chip chip-green">新增 {{ compare.added.length }}</span>
        <span class="chip">消失 {{ compare.removed.length }}</span>
        <span class="chip chip-amber">结论变化 {{ compare.changed.length }}</span>
      </div>
      <template v-if="compare.status === 'OK'">
        <div v-if="!compare.added.length && !compare.removed.length && !compare.changed.length" class="hint">
          与基线完全一致，没有新增、消失或结论变化的声明。
        </div>
        <div class="diff-list" v-if="compare.added.length">
          <div v-for="it in compare.added" :key="'a' + it.claimId" class="diff-item">
            <span class="chip chip-green">新增</span>
            <span class="rule-tag">{{ ruleLabel(it.ruleId) }}</span>
            <span class="mono">{{ it.expected }}</span>
            <span class="claim-verdict" :class="'v-' + it.verdict.toLowerCase()">{{ verdictLabel(it.verdict) }}</span>
            <span class="muted">{{ it.claimText }}</span>
          </div>
        </div>
        <div class="diff-list" v-if="compare.removed.length">
          <div v-for="it in compare.removed" :key="'r' + it.claimId" class="diff-item">
            <span class="chip">消失</span>
            <span class="rule-tag">{{ ruleLabel(it.ruleId) }}</span>
            <span class="mono">{{ it.expected }}</span>
            <span class="claim-verdict" :class="'v-' + it.verdict.toLowerCase()">{{ verdictLabel(it.verdict) }}</span>
            <span class="muted">{{ it.claimText }}</span>
          </div>
        </div>
        <div class="diff-list" v-if="compare.changed.length">
          <div v-for="it in compare.changed" :key="'c' + it.claimId" class="diff-item">
            <span class="chip chip-amber">变化</span>
            <span class="rule-tag">{{ ruleLabel(it.ruleId) }}</span>
            <span class="mono">{{ it.fromExpected }}</span>
            <span class="diff-arrow">→</span>
            <span class="mono">{{ it.toExpected }}</span>
            <span class="diff-arrow">|</span>
            <span class="claim-verdict" :class="'v-' + String(it.fromVerdict).toLowerCase()">{{ verdictLabel(it.fromVerdict) }}</span>
            <span class="diff-arrow">→</span>
            <span class="claim-verdict" :class="'v-' + String(it.toVerdict).toLowerCase()">{{ verdictLabel(it.toVerdict) }}</span>
          </div>
        </div>
      </template>
      <div v-else-if="compare.status === 'SELF'" class="hint">
        这条记录本身就是基线。改完文档或代码后点「重新核验」，新记录会自动与它对比，显示新增、消失和结论变化。
      </div>
      <div v-else class="hint">
        还没有基线。点「设为基线」锁定这一版，之后的核验会列出相对它的差异（修复清单）。
      </div>
    </div>

    <!-- 过滤 -->
    <div class="filters">
      <button v-for="f in filters" :key="f.value" class="filter-btn" :class="{ active: filter === f.value }" @click="filter = f.value">
        {{ f.label }} <span class="count">{{ countOf(f.value) }}</span>
      </button>
      <span class="filter-note" v-if="run.baselineRunId">基线 #{{ run.baselineRunId }}</span>
    </div>

    <!-- 二级筛选：规则 / 关键词 / 只看未裁决 / 导出 -->
    <div class="filters filters2">
      <el-select v-model="ruleFilter" size="small" style="width: 150px">
        <el-option label="全部规则" value="ALL" />
        <el-option v-for="r in ruleOptions" :key="r.id" :label="`${r.label} (${r.count})`" :value="r.id" />
      </el-select>
      <el-input v-model="keyword" size="small" placeholder="搜声称值 / 实查值 / 原文 / key" clearable style="width: 230px" />
      <el-checkbox v-model="onlyUnadjudicated" size="small">只看未裁决</el-checkbox>
      <span class="spacer"></span>
      <span class="adj-progress" v-if="pendingCount">
        待处理（证伪/存疑）已裁决 {{ adjudicatedCount }} / {{ pendingCount }}
      </span>
      <el-button size="small" :disabled="!pendingCount" @click="exportRepairList">导出修复清单</el-button>
      <el-button size="small" @click="downloadReport('html')">导出 HTML</el-button>
      <el-button size="small" @click="downloadReport('json')">导出 JSON</el-button>
    </div>

    <!-- 声明卡片 -->
    <div class="claim-list" v-loading="loading">
      <div v-for="c in filtered" :key="c.claimId" class="claim-card" :class="'vc-' + c.verdict.toLowerCase()">
        <div class="claim-head">
          <span class="rule-tag">{{ ruleLabel(c.ruleId) }}</span>
          <span class="claim-verdict" :class="'v-' + c.verdict.toLowerCase()">{{ verdictLabel(c.verdict) }}</span>
          <span class="claim-line" v-if="c.docLine">
            <template v-if="c.docPath && multiDoc">{{ c.docPath }}:</template>第 {{ c.docLine }} 行
          </span>
          <span class="claim-key mono">{{ c.claimKey }}</span>
          <span class="spacer"></span>
          <el-button size="small" @click="openAdjudicate(c)">{{ c.adjudications && c.adjudications.length ? '再次裁决' : '裁决' }}</el-button>
        </div>
        <div class="claim-body">
          <div class="claim-text mono">{{ c.claimText }}</div>
          <div class="claim-verdict-row">
            <div class="kv"><span class="kv-k">文档声称</span><span class="kv-v">{{ c.expected }}</span></div>
            <div class="kv"><span class="kv-k">探针实查</span><span class="kv-v">{{ c.actual }}</span></div>
          </div>
          <div class="evidence" v-if="c.evidence && c.evidence.length">
            <div class="evidence-title">证据</div>
            <div v-for="(e, i) in c.evidence" :key="i" class="evidence-item">
              <span class="ev-kind">{{ e.kind === 'file' ? '文件' : '探针' }}</span>
              <span v-if="e.path" class="mono ev-path">{{ e.path }}<template v-if="e.line">:{{ e.line }}</template></span>
              <span class="ev-detail">{{ e.detail }}</span>
              <div v-if="e.excerpt" class="ev-excerpt mono">{{ e.excerpt }}</div>
            </div>
          </div>
          <div class="adjudications" v-if="c.adjudications && c.adjudications.length">
            <div class="adj-item" v-for="a in c.adjudications" :key="a.adjId">
              <span class="adj-tag">{{ decisionLabel(a.decision) }}</span>
              <span class="adj-note">{{ a.note || '（无备注）' }}</span>
              <span class="adj-time">{{ a.createdAt }}</span>
              <el-button link size="small" type="danger" @click="removeAdj(a)">撤销</el-button>
            </div>
          </div>
        </div>
      </div>
      <div v-if="!loading && !filtered.length" class="empty">这个筛选下没有声明。</div>
    </div>

    <!-- 写法建议弹框 -->
    <el-dialog v-model="helpVisible" title="怎样把硬事实写到可核验" width="640px">
      <p class="hint">覆盖度低时不代表文档写得不对，而是能用机器对账的内容太少。按下面写，能核的就多了：</p>
      <ol class="help-list">
        <li><b>数字写具体值</b>：<code>4 张表</code>、<code>17 个接口</code>、<code>68 个 jar</code>、<code>15 条事件</code>；不写「若干」「大量」「一键」。写不出数字就删那句。</li>
        <li><b>文件名 / 路径写完整</b>：<code>reset-db.bat</code>、<code>src/api/request.ts</code>、<code>pom.xml</code>；不写「相关脚本」。</li>
        <li><b>版本写主版本</b>：<code>Vue 3</code>、<code>Jakarta Servlet 6</code>、<code>MySQL 8</code>；不写「最新版」。</li>
        <li><b>目录树用标准缩进</b>：<code>├──</code> / <code>└──</code>，每级缩进一次，机器会还原成相对路径逐个查。</li>
        <li><b>命令写全</b>：<code>npm run dev</code>、<code>sql/schema.sql</code>；脚本名要真的在仓库里。</li>
        <li><b>引用 / 举例用「」包起来</b>：如「607 个 jar」；引号内是引用，不当你的声明。</li>
        <li><b>规则说明这类示例段落加豁免</b>：用 <code>&lt;!-- claimcheck:ignore-start --&gt;</code> … <code>&lt;!-- claimcheck:ignore-end --&gt;</code> 包住，单行加 <code>&lt;!-- claimcheck:ignore-line --&gt;</code>。</li>
        <li><b>过期就改准，不改含糊</b>：脚本删了就删掉那句，不要把「双击 start.bat」改成「一键启动」。</li>
      </ol>
      <template #footer><el-button type="primary" @click="helpVisible = false">知道了</el-button></template>
    </el-dialog>

    <!-- 裁决对话框 -->
    <el-dialog v-model="adjVisible" title="人工裁决" width="520px">
      <div class="claim-text mono" v-if="adjClaim">{{ adjClaim.claimText }}</div>
      <p class="hint" v-if="adjClaim">
        {{ ruleLabel(adjClaim.ruleId) }}：声称「{{ adjClaim.expected }}」，实查「{{ adjClaim.actual }}」（{{ verdictLabel(adjClaim.verdict) }}）
      </p>
      <el-radio-group v-model="adjDecision" class="adj-choices">
        <el-radio value="FIX_DOC">改文档：声明与代码不一致，改文档</el-radio>
        <el-radio value="FIX_CODE">补代码：声明应该成立，去补代码</el-radio>
        <el-radio value="ACCEPT">接受现状：不处理，记录在案</el-radio>
        <el-radio value="CONFIRM">确认为真：人工复核后确认它成立</el-radio>
      </el-radio-group>
      <el-input v-model="adjNote" type="textarea" :rows="3" maxlength="400" show-word-limit placeholder="备注（可选）：打算怎么处理、为什么" />
      <template #footer>
        <el-button @click="adjVisible = false">取消</el-button>
        <el-button type="primary" :loading="adjSaving" @click="submitAdjudicate">提交裁决</el-button>
      </template>
    </el-dialog>
  </div>

  <div v-else class="empty" v-loading="loading" style="margin-top: 40px">正在加载核验报告…</div>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import * as echarts from 'echarts'
import { api } from '../api'

const route = useRoute()
const router = useRouter()

const loading = ref(false)
const run = ref<any>(null)
const claims = ref<any[]>([])
const compare = ref<any>(null)
const filter = ref('ALL')
const ruleFilter = ref('ALL')
const keyword = ref('')
const onlyUnadjudicated = ref(false)
const helpVisible = ref(false)
const chartEl = ref<HTMLElement | null>(null)
let chart: any = null

const rerunning = ref(false)
const baselining = ref(false)

const adjVisible = ref(false)
const adjSaving = ref(false)
const adjClaim = ref<any>(null)
const adjDecision = ref('FIX_DOC')
const adjNote = ref('')

const filters = [
  { value: 'ALL', label: '全部' },
  { value: 'REFUTED', label: '证伪' },
  { value: 'UNSURE', label: '存疑' },
  { value: 'CONFIRMED', label: '证实' }
]

const RULE_LABEL: Record<string, string> = {
  FILE: '文件存在',
  JAR_COUNT: 'jar 数量',
  TABLE_COUNT: '数据表数量',
  ENDPOINT_COUNT: '接口数量',
  DATA_COUNT: '库中记录数',
  NPM_SCRIPT: 'npm 脚本',
  ROLE: '角色标识',
  TECH: '技术依赖',
  TREE: '目录树项',
  CONFLICT: '文档内矛盾',
  GITIGNORE: '忽略规则',
  SECRET_SCAN: '密钥扫描'
}
const VERDICT_LABEL: Record<string, string> = { CONFIRMED: '证实', REFUTED: '证伪', UNSURE: '存疑' }
const DECISION_LABEL: Record<string, string> = { FIX_DOC: '改文档', FIX_CODE: '补代码', ACCEPT: '接受现状', CONFIRM: '确认为真' }

const ruleLabel = (id: string) => RULE_LABEL[id] || id
const verdictLabel = (v: string) => VERDICT_LABEL[v] || v
const decisionLabel = (d: string) => DECISION_LABEL[d] || d

const hasAdj = (c: any) => !!(c.adjudications && c.adjudications.length)
const multiDoc = computed(() => {
  const docs = String(run.value?.docPath || '').split(',').map((s: string) => s.trim()).filter(Boolean)
  return docs.length > 1
})

const ruleOptions = computed(() => {
  const m: Record<string, number> = {}
  for (const c of claims.value) m[c.ruleId] = (m[c.ruleId] || 0) + 1
  return Object.keys(m).map((id) => ({ id, label: ruleLabel(id), count: m[id] }))
})

const pendingClaims = computed(() => claims.value.filter((c) => c.verdict !== 'CONFIRMED'))
const pendingCount = computed(() => pendingClaims.value.length)
const adjudicatedCount = computed(() => pendingClaims.value.filter(hasAdj).length)

// 覆盖度：每千字有多少条可核验声明（写得太简单时，「0 证伪」并不说明文档没问题）
const density = computed<number | null>(() => {
  const chars = Number(run.value?.docChars || 0)
  // 文档太短（<500 字）时密度没意义，不显示覆盖度条
  if (chars < 500) return null
  return Math.round((claims.value.length / (chars / 1000)) * 10) / 10
})
const coverageLevel = computed(() => {
  const d = density.value
  if (d === null) return 'ok'
  if (d < 1) return 'low'
  if (d < 2) return 'thin'
  return 'ok'
})

const filtered = computed(() => {
  let list = claims.value
  if (filter.value !== 'ALL') list = list.filter((c) => c.verdict === filter.value)
  if (ruleFilter.value !== 'ALL') list = list.filter((c) => c.ruleId === ruleFilter.value)
  if (onlyUnadjudicated.value) list = list.filter((c) => !hasAdj(c))
  const kw = keyword.value.trim().toLowerCase()
  if (kw) {
    list = list.filter((c) =>
      [c.claimKey, c.claimText, c.expected, c.actual]
        .some((v) => String(v ?? '').toLowerCase().includes(kw))
    )
  }
  return list
})

/** 整份报告导出：后端带 Content-Disposition，浏览器直接下载 */
function downloadReport(fmt: 'html' | 'json') {
  if (!run.value) return
  window.open(api.exportUrl(run.value.runId, fmt), '_blank')
}

/** 导出修复清单（Markdown）：证伪与存疑条目 + 已记的裁决，方便贴进任务清单 */
function exportRepairList() {
  if (!run.value) return
  const rows = pendingClaims.value
  const esc = (s: any) => String(s ?? '').replace(/\|/g, '\\|').replace(/\n/g, ' ')
  const lines: string[] = []
  lines.push(`# 修复清单 · ${run.value.projectName}`)
  lines.push('')
  lines.push(`- 文档：\`${run.value.docPath}\`（${run.value.docChars} 字符）`)
  lines.push(`- 核验：#${run.value.runId}（${run.value.createdAt}）`)
  lines.push(`- 合计：${run.value.total} 条声明，证实 ${run.value.confirmed} / 证伪 ${run.value.refuted} / 存疑 ${run.value.unsure}`)
  lines.push(`- 待处理：${rows.length} 条（已裁决 ${adjudicatedCount.value} 条）`)
  lines.push('')
  lines.push('| # | 结论 | 规则 | 文档行 | 文档声称 | 探针实查 | 裁决 | 声明原文 |')
  lines.push('|---|---|---|---|---|---|---|---|')
  rows.forEach((c, i) => {
    const adj = hasAdj(c) ? c.adjudications.map((a: any) => `${decisionLabel(a.decision)}${a.note ? '：' + a.note : ''}`).join('；') : '—'
    lines.push(`| ${i + 1} | ${verdictLabel(c.verdict)} | ${ruleLabel(c.ruleId)} | ${c.docLine} | ${esc(c.expected)} | ${esc(c.actual)} | ${esc(adj)} | ${esc(c.claimText)} |`)
  })
  const blob = new Blob([lines.join('\n')], { type: 'text/markdown;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = `修复清单-${run.value.projectName}-run${run.value.runId}.md`
  document.body.appendChild(a)
  a.click()
  document.body.removeChild(a)
  URL.revokeObjectURL(url)
}

function countOf(v: string) {
  if (!claims.value) return 0
  if (v === 'ALL') return claims.value.length
  return claims.value.filter((c) => c.verdict === v).length
}

async function load() {
  const id = Number(route.params.id)
  if (!id) return
  loading.value = true
  try {
    const data = await api.runDetail(id)
    run.value = data.run
    claims.value = data.claims || []
    compare.value = await api.compare(id)
    filter.value = 'ALL'
    ruleFilter.value = 'ALL'
    keyword.value = ''
    onlyUnadjudicated.value = false
    await nextTick()
    renderChart()
  } catch (e: any) {
    ElMessage.error(e.message || '加载失败')
  } finally {
    loading.value = false
  }
}

function renderChart() {
  if (!chartEl.value || !run.value) return
  if (!chart) chart = echarts.init(chartEl.value)
  chart.setOption({
    tooltip: { trigger: 'item', formatter: '{b}: {c} ({d}%)' },
    series: [{
      type: 'pie',
      radius: ['55%', '80%'],
      center: ['50%', '50%'],
      label: { show: false },
      itemStyle: { borderColor: '#fff', borderWidth: 2 },
      data: [
        { value: run.value.confirmed, name: '证实', itemStyle: { color: '#16a34a' } },
        { value: run.value.refuted, name: '证伪', itemStyle: { color: '#dc2626' } },
        { value: run.value.unsure, name: '存疑', itemStyle: { color: '#d97706' } }
      ]
    }]
  })
}

function onResize() { chart && chart.resize() }

async function rerun() {
  if (!run.value) return
  rerunning.value = true
  try {
    const r = await api.runProject(run.value.projectId)
    ElMessage.success(`已重新核验：${r.total} 条声明`)
    router.replace(`/runs/${r.runId}`)
  } catch (e: any) {
    ElMessage.error(e.message || '核验失败')
  } finally {
    rerunning.value = false
  }
}

async function setBaseline() {
  if (!run.value) return
  baselining.value = true
  try {
    await api.setBaseline(run.value.runId)
    ElMessage.success('已设为基线')
    await load()
  } catch (e: any) {
    ElMessage.error(e.message || '设置失败')
  } finally {
    baselining.value = false
  }
}

async function removeRun() {
  if (!run.value) return
  try {
    await ElMessageBox.confirm(`删除核验记录 #${run.value.runId} 及其全部声明与裁决？`, '删除记录', { type: 'warning' })
    await api.deleteRun(run.value.runId)
    ElMessage.success('已删除')
    router.push('/projects')
  } catch (e: any) {
    if (e !== 'cancel' && e !== 'close') ElMessage.error(e.message || '删除失败')
  }
}

function openAdjudicate(c: any) {
  adjClaim.value = c
  adjDecision.value = 'FIX_DOC'
  adjNote.value = ''
  adjVisible.value = true
}

/** 撤销一条人工裁决（退错/改主意） */
async function removeAdj(a: any) {
  try {
    await ElMessageBox.confirm(`撤销这条裁决「${decisionLabel(a.decision)}」？`, '撤销裁决', { type: 'warning' })
    await api.removeAdjudication(a.claimId, a.adjId)
    ElMessage.success('已撤销')
    await load()
  } catch (e: any) {
    if (e !== 'cancel' && e !== 'close') ElMessage.error(e.message || '撤销失败')
  }
}

async function submitAdjudicate() {
  if (!adjClaim.value) return
  adjSaving.value = true
  try {
    await api.adjudicate(adjClaim.value.claimId, adjDecision.value, adjNote.value)
    adjVisible.value = false
    ElMessage.success('裁决已记录')
    await load()
  } catch (e: any) {
    ElMessage.error(e.message || '提交失败')
  } finally {
    adjSaving.value = false
  }
}

watch(() => route.params.id, (n, o) => { if (n && n !== o) load() })
onMounted(() => {
  load()
  window.addEventListener('resize', onResize)
})
onBeforeUnmount(() => {
  window.removeEventListener('resize', onResize)
  if (chart) { chart.dispose(); chart = null }
})
</script>

<style scoped>
.adj-choices { display: flex; flex-direction: column; gap: 6px; margin: 12px 0; align-items: flex-start; }
.adj-choices :deep(.el-radio) { height: auto; margin-right: 0; }
</style>
