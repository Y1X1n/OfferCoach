import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createApp, defineComponent, h } from 'vue'
import { usePolling, type PollingController, type PollingOptions } from './usePolling'

interface Deferred<T> {
  promise: Promise<T>
  resolve: (value: T) => void
}

function deferred<T>(): Deferred<T> {
  let resolve!: (value: T) => void
  const promise = new Promise<T>((res) => {
    resolve = res
  })
  return { promise, resolve }
}

async function flushMicrotasks(): Promise<void> {
  await Promise.resolve()
  await Promise.resolve()
}

/**
 * 轮询任务通常读响应式状态（例如当前路由的报告 id）。start→stop→start 之后，上一轮已经
 * 发出去的请求仍会返回：旧实现只看 `running`，一返回 false 就把新一轮一起停掉——新报告
 * 会永远停在"生成中"。
 */
describe('usePolling', () => {
  const apps: Array<ReturnType<typeof createApp>> = []

  beforeEach(() => {
    vi.useFakeTimers()
    apps.length = 0
  })

  afterEach(() => {
    while (apps.length) apps.pop()?.unmount()
    vi.useRealTimers()
    vi.restoreAllMocks()
  })

  function mountPolling(
    task: () => Promise<boolean>,
    options: number | PollingOptions = 1000,
  ): PollingController {
    let controller!: PollingController
    const app = createApp(
      defineComponent({
        setup() {
          controller = usePolling(task, options)
          return () => h('div')
        },
      }),
    )
    app.mount(document.createElement('div'))
    apps.push(app)
    if (!controller) throw new Error('usePolling 未初始化')
    return controller
  }

  it('旧一轮的迟到结果不会停掉新一轮', async () => {
    const pending: Array<(value: boolean) => void> = []
    const task = vi.fn(() => new Promise<boolean>((resolve) => pending.push(resolve)))
    const poller = mountPolling(task)

    poller.start()
    await vi.advanceTimersByTimeAsync(1000)
    expect(task).toHaveBeenCalledTimes(1)
    expect(pending).toHaveLength(1)

    // 切换报告：停掉旧轮询，再为新的报告起一轮
    poller.stop()
    poller.start()

    // 旧请求此时返回 false（它读到的是切换前的状态），不能影响新一轮
    pending[0]?.(false)
    await vi.advanceTimersByTimeAsync(0)
    await vi.advanceTimersByTimeAsync(1000)

    expect(task).toHaveBeenCalledTimes(2)

    // 新一轮返回 true 时应继续排下一轮（确认 stop 没有被误触发）
    pending[1]?.(true)
    await vi.advanceTimersByTimeAsync(0)
    await vi.advanceTimersByTimeAsync(3000)
    expect(task.mock.calls.length).toBeGreaterThan(2)
  })

  it('任务返回 false 时停止轮询', async () => {
    const task = vi.fn(() => Promise.resolve(false))
    const poller = mountPolling(task)

    poller.start()
    await vi.advanceTimersByTimeAsync(1000)
    await vi.advanceTimersByTimeAsync(60000)

    expect(task).toHaveBeenCalledTimes(1)
  })

  it('task 返回 true 继续轮询，返回 false 后停止', async () => {
    const task = vi
      .fn<() => Promise<boolean>>()
      .mockResolvedValueOnce(true)
      .mockResolvedValueOnce(false)
    const controller = mountPolling(task, { intervalMs: 1000, factor: 1 })

    controller.start()
    await vi.advanceTimersByTimeAsync(1000)
    expect(task).toHaveBeenCalledTimes(1)
    await vi.advanceTimersByTimeAsync(1000)
    expect(task).toHaveBeenCalledTimes(2)
    await vi.advanceTimersByTimeAsync(5000)
    expect(task).toHaveBeenCalledTimes(2)
  })

  it('重启后旧 tick 的迟到 false 不会停掉新轮询', async () => {
    const first = deferred<boolean>()
    const second = deferred<boolean>()
    const third = deferred<boolean>()
    const task = vi
      .fn<() => Promise<boolean>>()
      .mockReturnValueOnce(first.promise)
      .mockReturnValueOnce(second.promise)
      .mockReturnValueOnce(third.promise)
    const controller = mountPolling(task, { intervalMs: 1000, factor: 1 })

    controller.start()
    await vi.advanceTimersByTimeAsync(1000)
    expect(task).toHaveBeenCalledTimes(1)

    controller.start()
    await vi.advanceTimersByTimeAsync(1000)
    expect(task).toHaveBeenCalledTimes(2)

    // 旧代次 tick 迟到返回 false：不能停止当前代次
    first.resolve(false)
    await flushMicrotasks()
    second.resolve(true)
    await flushMicrotasks()
    await vi.advanceTimersByTimeAsync(1000)
    expect(task).toHaveBeenCalledTimes(3)

    third.resolve(false)
    await flushMicrotasks()
  })

  it('重启后旧 tick 的迟到 true 不会叠加双定时器', async () => {
    const first = deferred<boolean>()
    const second = deferred<boolean>()
    const task = vi
      .fn<() => Promise<boolean>>()
      .mockReturnValueOnce(first.promise)
      .mockReturnValueOnce(second.promise)
      .mockResolvedValue(false)
    const controller = mountPolling(task, { intervalMs: 1000, factor: 1 })

    controller.start()
    await vi.advanceTimersByTimeAsync(1000)
    controller.start()
    await vi.advanceTimersByTimeAsync(1000)
    expect(task).toHaveBeenCalledTimes(2)

    // 当前代次先排好下一次定时器，旧代次迟到返回 true 不应再排一个
    second.resolve(true)
    await flushMicrotasks()
    first.resolve(true)
    await flushMicrotasks()
    await vi.advanceTimersByTimeAsync(1000)
    expect(task).toHaveBeenCalledTimes(3)
  })

  it('stop 后迟到的 task 结果不会继续排期', async () => {
    const pending = deferred<boolean>()
    const task = vi.fn<() => Promise<boolean>>().mockReturnValueOnce(pending.promise)
    const controller = mountPolling(task, { intervalMs: 1000, factor: 1 })

    controller.start()
    await vi.advanceTimersByTimeAsync(1000)
    expect(task).toHaveBeenCalledTimes(1)
    controller.stop()
    pending.resolve(true)
    await flushMicrotasks()
    await vi.advanceTimersByTimeAsync(5000)
    expect(task).toHaveBeenCalledTimes(1)
  })

  it('超过 slowAfterMs 后标记 slow', async () => {
    const task = vi.fn<() => Promise<boolean>>().mockResolvedValue(true)
    const controller = mountPolling(task, {
      intervalMs: 1000,
      factor: 1,
      slowAfterMs: 1000,
    })

    controller.start()
    expect(controller.slow.value).toBe(false)
    await vi.advanceTimersByTimeAsync(1000)
    expect(controller.slow.value).toBe(true)
    controller.stop()
  })

  it('pauseWhenHidden 隐藏后恢复时旧 tick 迟到返回不会叠加双定时器', async () => {
    let hidden = false
    Object.defineProperty(document, 'hidden', { configurable: true, get: () => hidden })
    try {
      const first = deferred<boolean>()
      const second = deferred<boolean>()
      const task = vi
        .fn<() => Promise<boolean>>()
        .mockReturnValueOnce(first.promise)
        .mockReturnValueOnce(second.promise)
        .mockResolvedValue(false)
      const controller = mountPolling(task, {
        intervalMs: 1000,
        factor: 1,
        pauseWhenHidden: true,
      })

      controller.start()
      await vi.advanceTimersByTimeAsync(1000)
      expect(task).toHaveBeenCalledTimes(1)

      // 第一次 tick 在途时隐藏再恢复：恢复后立即补一次 tick。
      hidden = true
      document.dispatchEvent(new Event('visibilitychange'))
      hidden = false
      document.dispatchEvent(new Event('visibilitychange'))
      await vi.advanceTimersByTimeAsync(1)
      expect(task).toHaveBeenCalledTimes(2)

      // 旧代次 tick 此时才返回 true：不能排新定时器，否则 1s 后会出现第三次任务。
      first.resolve(true)
      await flushMicrotasks()
      await vi.advanceTimersByTimeAsync(1000)
      expect(task).toHaveBeenCalledTimes(2)

      second.resolve(false)
      await flushMicrotasks()
    } finally {
      Reflect.deleteProperty(document, 'hidden')
    }
  })
})
