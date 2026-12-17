import { detectEdits, editSignal, sampleSignal } from './debug-trace.mjs'

const verdicts = new Map([
  ['OK','pass'], ['AC','pass'], ['ACCEPTED','pass'], ['WA','wa'], ['WRONG_ANSWER','wa'],
  ['TLE','tle'], ['TIME_LIMIT_EXCEEDED','tle'], ['RE','re'], ['RUNTIME_ERROR','re'],
  ['MLE','mle'], ['MEMORY_LIMIT_EXCEEDED','mle'], ['CE','ce'], ['COMPILATION_ERROR','ce'],
])

// Use the existing IDE connection. No new directory traversal, file watcher or execution.
// Raw code is retained only in memory for the most recent linked files of this account.
export function createIdeDiagnosis(request, notify, epoch) {
  const files = new Map()
  let pending = Promise.resolve()
  function enqueue(ctx, build) {
    if (!ctx?.problemId || !ctx.traceLinked || !build) return
    const { problemId, taskId = '', filePath = '', accountEpoch } = ctx
    if (accountEpoch !== epoch()) return
    const root = '/diagnosis/' + encodeURIComponent(problemId)
    pending = pending.then(async () => {
      if (accountEpoch !== epoch()) return
      const link = await request(root + '/ide-target?task=' + encodeURIComponent(taskId), 'GET')
      if (!link?.username || typeof link.taskId !== 'string' || accountEpoch !== epoch()) return
      const key = JSON.stringify([link.username,problemId,link.taskId,filePath])
      const previous = files.get(key) || {}
      const event = await build(previous)
      if (accountEpoch !== epoch()) return
      if (filePath) {
        files.delete(key)
        files.set(key,previous)
        if (files.size > 4) files.delete(files.keys().next().value)
      }
      if (!event) return
      const url = root + '/events?task=' + encodeURIComponent(link.taskId) + '&owner=' + encodeURIComponent(link.username)
      const send = () => request(url,'POST',event)
      try { await send() }
      catch (e) {
        if (e?.statusCode !== 409 || accountEpoch !== epoch()) throw e
        await send()
      }
      if (accountEpoch === epoch()) notify({ username: link.username, problemId, taskId: link.taskId })
    }).catch(() => {}) // A missing/closed practice or offline backend must not block a save or submission.
    return pending
  }
  const supported = (ctx, text) => !!ctx?.filePath && !!text?.trim() && text.length <= 240000
  return {
    reset() { files.clear() },
    saved(ctx, code) {
      if (ctx?.dirty || !supported(ctx,code)) return
      return enqueue(ctx, previous => {
        if (previous.saved === code) return null
        const patches = detectEdits(previous.saved || '',code,'cpp')
        previous.saved = code
        return editSignal(patches)
      })
    },
    checked(ctx, code, result) {
      if (!supported(ctx,code) || !result?.ok || result.stage !== 'done') return
      return enqueue(ctx, async previous => {
        const patches = detectEdits(previous.tested || previous.saved || '',code,'cpp')
        previous.saved = previous.tested = code
        const event = await sampleSignal(result,ctx.samples,patches,ctx.timeLimitMs || 2000)
        return event && { ...event, source:'ide' }
      })
    },
    judged(ctx, verdict) {
      const result = verdicts.get(String(verdict).trim().toUpperCase())
      if (!result) return
      return enqueue(ctx, () => ({
        id: crypto.randomUUID(), source:'judge', result, patches:[], total:1, first:0, difference:'', suite:'',
      }))
    },
  }
}
