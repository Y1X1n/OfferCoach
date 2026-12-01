<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { RouterLink, useRoute } from 'vue-router'
import { ArrowLeft, Bell, FileText, Loader2, Printer, RotateCcw } from 'lucide-vue-next'
import PageHeader from '@/components/common/PageHeader.vue'
import AsyncState from '@/components/common/AsyncState.vue'
import RadarChart from '@/components/charts/RadarChart.vue'
import ScoreRing from '@/components/charts/ScoreRing.vue'
import DimensionBars from '@/components/report/DimensionBars.vue'
import ImprovementPlanList from '@/components/report/ImprovementPlanList.vue'
import ReportInsightCards from '@/components/report/ReportInsightCards.vue'
import ReportQuestionItem from '@/components/report/ReportQuestionItem.vue'
import Alert from '@/components/ui/Alert.vue'
import Button from '@/components/ui/Button.vue'
import Card from '@/components/ui/Card.vue'
import Spinner from '@/components/ui/Spinner.vue'
import { ApiError, errorMessage } from '@/api/client'
import * as reportsApi from '@/api/reports'
import { usePolling } from '@/composables/usePolling'
import { useToast } from '@/composables/useToast'
import type { Report } from '@/types'
import { formatDate, formatScore } from '@/utils/format'
import { buildReportFileName } from '@/utils/reportExport'

const route = useRoute()
const { toast } = useToast()

const reportId = computed(() => {
  const value = route.params.id
  return Array.isArray(value) ? (value[0] ?? '') : (value ?? '')
})

const report = ref<Report | null>(null)
const loading = ref(true)
const error = ref<string | null>(null)
const notFound = ref(false)
const retrying = ref(false)
const notificationsSupported = typeof Notification !== 'undefined'
const notificationsGranted = ref(notificationsSupported && Notification.permission === 'granted')

const poller = usePolling(
  async () => {
    const id = reportId.value
    try {
      const next = await reportsApi.getReport(id)
      // 轮询结果只在仍停留在同一份报告时生效：任务发出去之后用户可能已经切到别的报告，
      // 迟到响应会把页面覆盖回旧报告，甚至为一份早已完成的报告弹出"已生成"提示。
      if (id !== reportId.value) return false
      report.value = next
      if (next.status === 'GENERATING') return true
      if (next.status === 'READY') {
        toast('报告已生成', 'success')
        if (
          document.hidden &&
          typeof Notification !== 'undefined' &&
          Notification.permission === 'granted'
        ) {
          new Notification('面试报告已生成', { body: '可以回到 OfferCoach 查看逐题反馈与改进计划' })
        }
      }
      return false
    } catch (cause) {
      // 404 说明报告不存在；其他瞬时错误继续轮询，避免一次断网就永久停在“生成中”。
      return !(cause instanceof ApiError && cause.status === 404)
    }
  },
  {
    intervalMs: 2000,
    maxIntervalMs: 15000,
    factor: 1.5,
    slowAfterMs: 60_000,
    pauseWhenHidden: true,
  },
)
const reportSlow = poller.slow

async function enableNotifications(): Promise<void> {
  if (typeof Notification === 'undefined') return
  const permission = await Notification.requestPermission()
  notificationsGranted.value = permission === 'granted'
  if (permission === 'granted') toast('完成提醒已开启', 'success', '报告生成后会发送浏览器通知')
}

const scoreVerdict = computed(() => {
  const score = report.value?.overallScore ?? 0
  if (score >= 85) return '表现稳定，继续保持'
  if (score >= 70) return '整体良好，仍有提升空间'
  if (score >= 60) return '基础完整，建议针对性补强'
  return '建议先打磨结论与结构'
})

/**
 * 加载当前路由上的报告。同一个组件实例会被复用（/reports/1 → /reports/2），
 * 所以每轮加载取一个序号：只有最后一次加载允许写状态，避免先发的请求后回来覆盖。
 */
let loadSeq = 0

async function loadReport(): Promise<void> {
  const seq = ++loadSeq
  const id = reportId.value
  loading.value = true
  error.value = null
  notFound.value = false
  report.value = null
  try {
    const next = await reportsApi.getReport(id)
    if (seq !== loadSeq) return
    report.value = next
    if (next.status === 'GENERATING') poller.start()
  } catch (cause) {
    if (seq !== loadSeq) return
    if (cause instanceof ApiError && cause.status === 404) notFound.value = true
    else error.value = errorMessage(cause, '报告加载失败')
  } finally {
    if (seq === loadSeq) loading.value = false
  }
}

async function retryGenerate(): Promise<void> {
  const target = report.value
  if (retrying.value || !target) return
  retrying.value = true
  try {
    await reportsApi.retryReport(target.id)
    // 重试请求飞行期间用户可能已经切到别的报告：只改同一份报告的状态，否则会把新报告
    // 标成“生成中”并起一轮错误的轮询。
    if (report.value?.id !== target.id) return
    report.value.status = 'GENERATING'
    poller.start()
    toast('已提交重试', 'info', '报告已回到生成中，不重复扣额度')
  } catch (cause) {
    toast('重试失败', 'error', errorMessage(cause))
  } finally {
    retrying.value = false
  }
}

function onPrintReport(): void {
  const target = report.value
  if (!target) return
  const previousTitle = document.title
  const wasDark = document.documentElement.classList.contains('dark')
  const details = Array.from(document.querySelectorAll<HTMLDetailsElement>('main details'))
  const openStates = details.map((item) => item.open)
  document.title = buildReportFileName(target.company, target.role, target.generatedAt)
  document.documentElement.classList.remove('dark')
  details.forEach((item) => {
    item.open = true
  })
  let restored = false
  const restore = () => {
    if (restored) return
    restored = true
    document.title = previousTitle
    document.documentElement.classList.toggle('dark', wasDark)
    details.forEach((item, index) => {
      item.open = openStates[index] ?? false
    })
    window.removeEventListener('afterprint', restore)
  }
  window.addEventListener('afterprint', restore)
  window.print()
  window.setTimeout(restore, 1000)
}

// 路由参数变化时组件不会重建，必须显式重新加载；旧的生成轮询也要停掉，
// 否则它会继续按新 id 轮询并抢在前面覆盖页面状态。
watch(reportId, () => {
  poller.stop()
  void loadReport()
})

onMounted(() => {
  void loadReport()
})

onBeforeUnmount(() => {
  poller.stop()
})
</script>

<template>
  <div class="animate-fade-up">
    <PageHeader title="面试报告" description="逐题证据、五维能力与下一步改进计划，都可以带走复盘">
      <template #actions>
        <Button
          v-if="report?.status === 'READY'"
          variant="secondary"
          class="print:hidden"
          @click="onPrintReport"
        >
          <Printer class="h-4 w-4" aria-hidden="true" />
          打印 / 存为 PDF
        </Button>
        <RouterLink
          to="/reports"
          class="inline-flex h-10 items-center justify-center gap-2 rounded-md border border-border bg-transparent px-4 text-sm font-medium text-text transition-colors hover:bg-surface-2 print:hidden"
        >
          <ArrowLeft class="h-4 w-4" aria-hidden="true" />
          返回报告列表
        </RouterLink>
      </template>
    </PageHeader>

    <AsyncState
      :loading="loading"
      :error="error"
      error-title="报告加载失败"
      :loading-lines="6"
      class="mt-5"
      @retry="loadReport"
    >
      <Card v-if="notFound" padding="lg" class="mt-1">
        <div class="flex flex-col items-center py-6 text-center">
          <span
            class="flex h-12 w-12 items-center justify-center rounded-full bg-surface-2 text-text-muted"
          >
            <FileText class="h-5 w-5" aria-hidden="true" />
          </span>
          <h2 class="mt-4 text-sm font-semibold text-text">没有找到这份报告</h2>
          <p class="mt-1 max-w-sm text-sm text-text-muted">
            报告可能已被删除，或链接中的编号不正确。可以返回列表查看全部报告。
          </p>
          <RouterLink
            to="/reports"
            class="mt-5 inline-flex h-10 items-center justify-center gap-2 rounded-md bg-brand px-4 text-sm font-medium text-brand-foreground"
          >
            <ArrowLeft class="h-4 w-4" aria-hidden="true" />
            返回报告列表
          </RouterLink>
        </div>
      </Card>

      <Card v-else-if="!report" padding="lg" class="mt-1">
        <Alert variant="info" title="报告暂不可用" description="可以稍后刷新页面再试。" />
      </Card>

      <Card v-else-if="report.status === 'GENERATING'" padding="lg" class="mt-1">
        <div class="flex flex-col items-center py-10 text-center">
          <span
            class="flex h-12 w-12 items-center justify-center rounded-full bg-surface-2 text-text-2"
          >
            <Loader2 class="h-5 w-5 animate-spin" aria-hidden="true" />
          </span>
          <h2 class="mt-4 text-base font-semibold text-text">报告生成中</h2>
          <p class="mt-1 max-w-md text-sm leading-6 text-text-muted">
            正在汇总逐题评分与改进计划，通常需要 20 秒左右；完成后会自动展示。
          </p>
          <Spinner class="mt-4" size="sm" label="生成中" />
          <Alert
            v-if="reportSlow"
            variant="info"
            class="mt-4 max-w-md text-left"
            title="生成时间比平时更长"
            description="可以先去忙别的，稍后回来刷新；报告不会因为离开页面而丢失。"
          />
          <Button
            v-if="!notificationsGranted && notificationsSupported"
            variant="outline"
            size="sm"
            class="mt-4"
            @click="enableNotifications"
          >
            <Bell class="h-3.5 w-3.5" aria-hidden="true" />
            开启完成提醒
          </Button>
        </div>
      </Card>

      <template v-else-if="report.status === 'FAILED'">
        <Alert
          variant="danger"
          title="报告生成失败"
          description="重试不会重复扣额度，失败后可由你手动重新发起生成。"
          class="mt-1"
        >
          <Button
            variant="outline"
            size="sm"
            class="mt-3"
            :loading="retrying"
            @click="retryGenerate"
          >
            <RotateCcw class="h-3.5 w-3.5" aria-hidden="true" />
            重试生成
          </Button>
        </Alert>
      </template>

      <template v-else>
        <Card
          padding="none"
          class="mt-5 overflow-hidden print:mt-2 print:border-0 print:shadow-none"
        >
          <div class="p-6 lg:p-8">
            <div class="flex flex-col gap-6 lg:flex-row lg:items-center lg:gap-10">
              <div class="flex justify-center lg:block">
                <ScoreRing
                  :score="report.overallScore ?? 0"
                  :size="160"
                  :label="report.scoringVersion === 2 ? '整场成绩' : '总分'"
                  :sublabel="scoreVerdict"
                />
              </div>

              <div class="min-w-0 flex-1">
                <p class="flex flex-wrap items-center gap-x-2 gap-y-1 text-2xs text-text-muted">
                  <span>模拟面试</span>
                  <span aria-hidden="true">·</span>
                  <span>{{ formatDate(report.generatedAt, true) }}</span>
                  <span aria-hidden="true">·</span>
                  <span>报告 #{{ report.id }}</span>
                </p>

                <h2 class="mt-2 text-xl font-medium tracking-tight text-text">本场面试总评</h2>
                <p class="mt-2 max-w-2xl text-sm leading-6 text-text-2">{{ report.summary }}</p>
                <p v-if="report.scoringMode === 'MIXED'" class="mt-2 text-xs text-text-muted">
                  本场部分回答由规则评分，部分由模型辅助评分。
                </p>

                <dl v-if="report.scoreCounts" class="mt-6 grid max-w-lg grid-cols-2 gap-4 border-t border-border pt-4 sm:grid-cols-3">
                  <div>
                    <dt class="text-2xs text-text-muted">已评分表现</dt>
                    <dd class="figure mt-1 text-lg text-text">{{ report.scoredPerformance == null ? '—' : formatScore(report.scoredPerformance) }}</dd>
                  </div>
                  <div>
                    <dt class="text-2xs text-text-muted">评分覆盖率</dt>
                    <dd class="figure mt-1 text-lg text-text">
                      {{ Math.round((report.scoringCoverage ?? 0) * 100) }}%
                      <span class="text-xs text-text-muted">{{ report.scoreCounts.scored }}/{{ report.scoreCounts.submitted }} 道已提交题</span>
                    </dd>
                  </div>
                  <div>
                    <dt class="text-2xs text-text-muted">共 {{ report.scoreCounts.total }} 题</dt>
                    <dd class="mt-1 text-sm text-text">跳过 {{ report.scoreCounts.skipped }} · 未答 {{ report.scoreCounts.unanswered }}</dd>
                  </div>
                </dl>
                <dl v-else class="mt-6 grid max-w-md grid-cols-3 gap-6 border-t border-border pt-4">
                  <div>
                    <dt class="text-2xs text-text-muted">覆盖题目</dt>
                    <dd class="figure mt-1 text-lg text-text">{{ report.breakdown.length }}</dd>
                  </div>
                  <div>
                    <dt class="text-2xs text-text-muted">表现亮点</dt>
                    <dd class="figure mt-1 text-lg text-text">{{ report.highlights.length }}</dd>
                  </div>
                  <div>
                    <dt class="text-2xs text-text-muted">风险项</dt>
                    <dd class="figure mt-1 text-lg text-text">{{ report.risks.length }}</dd>
                  </div>
                </dl>
              </div>
            </div>
          </div>
        </Card>

        <div class="mt-4 grid gap-4 lg:grid-cols-5">
          <Card class="lg:col-span-3 print:border-0 print:shadow-none">
            <div class="flex flex-wrap items-baseline justify-between gap-2">
              <h2 class="text-base font-medium text-text">五维能力</h2>
              <span class="text-2xs text-text-muted">单项满分 10 分</span>
            </div>

            <div class="mt-4 grid items-center gap-8 sm:grid-cols-[minmax(0,1fr)_auto]">
              <RadarChart v-if="report.radar.length" :items="report.radar" :size="260" />
              <div
                v-else
                class="flex h-48 items-center justify-center rounded-md border border-dashed border-border px-4 text-center text-sm text-text-muted"
              >
                本次没有生成雷达图数据
              </div>
              <div class="w-full sm:w-56">
                <DimensionBars :items="report.radar" />
              </div>
            </div>
          </Card>

          <div class="lg:col-span-2">
            <ReportInsightCards :highlights="report.highlights" :risks="report.risks" />
          </div>
        </div>

        <div class="mt-4">
          <ImprovementPlanList :items="report.improvementPlan" />
        </div>

        <section class="mt-4 print:mt-2" aria-labelledby="report-breakdown-title">
          <Card class="print:border-0 print:shadow-none">
            <div class="flex flex-wrap items-baseline justify-between gap-2">
              <h2 id="report-breakdown-title" class="text-base font-medium text-text">逐题拆解</h2>
              <div class="flex items-baseline gap-2 text-xs text-text-muted">
                <span class="figure">{{ report.breakdown.length }} 题</span>
                <span>展开查看回答、证据与建议</span>
              </div>
            </div>

            <div v-if="report.breakdown.length" class="mt-4 space-y-2.5">
              <ReportQuestionItem
                v-for="(item, index) in report.breakdown"
                :key="item.questionId"
                :item="item"
                :open="index === 0"
              />
            </div>
            <p v-else class="mt-4 text-sm leading-6 text-text-muted">
              这份报告还没有逐题记录，可以重新完成一场模拟面试获取完整拆解
            </p>
          </Card>
        </section>

        <p v-if="report.overallScore !== null" class="sr-only">
          报告总分 {{ formatScore(report.overallScore) }}。
        </p>
      </template>
    </AsyncState>
  </div>
</template>
