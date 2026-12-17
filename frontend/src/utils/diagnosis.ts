import { api, ApiError } from '../api'
import type { TraceEvent } from '../../../desktop/debug-trace.mjs'

export interface TraceScope { problemId: string; taskId?: string; username: string }
export interface Proof { kind: string; text: string }
export interface Diagnosis {
  status: 'insufficient' | 'analyzing' | 'confirmed' | 'pending' | 'muted' | 'removed' | 'locked' | 'dismissed'
  token: string
  message: string
  provider: string
  inProgress: boolean
  evidence: Proof[]
  records: number
  proposal: {
    summary: string; category: string; topic: string; check: string
    strength: string; engine: 'model' | 'local'; reason: string
  } | null
}

export const modelUpdate = 'coach:diagnosis-model-changed'
export const traceUpdate = 'coach:diagnosis-updated'
export function traceUrl(scope: TraceScope, action = '') {
  return '/diagnosis/' + encodeURIComponent(scope.problemId) + action +
    '?task=' + encodeURIComponent(scope.taskId || '') + '&owner=' + encodeURIComponent(scope.username)
}
export function notifyTrace(scope: TraceScope, error = false) {
  window.dispatchEvent(new CustomEvent(traceUpdate, { detail: { key: traceUrl(scope), error } }))
}

const writes = new Map<string, Promise<void>>()
export function pendingWrites(scope: TraceScope) { return writes.get(traceUrl(scope)) }

// Serialize uploads (including hashing) in run order. A failed diagnostic must never
// prevent running code, switching tabs or saving the normal practice review.
export function reportSignal(scope: TraceScope, input: TraceEvent | null | Promise<TraceEvent | null>) {
  if (!input || !scope.problemId || !scope.username) return
  const key = traceUrl(scope)
  const previous = writes.get(key) ?? Promise.resolve()
  const pending = Promise.resolve(input).catch(() => null)
  const operation = previous.then(async () => {
    const body = await pending
    if (!body) return
    const save = () => api(traceUrl(scope, '/events'), 'POST', body)
    try { await save() }
    catch (error) {
      if (error instanceof ApiError && error.status === 409) await save()
      else throw error
    }
    notifyTrace(scope)
  }).catch(() => notifyTrace(scope, true)).finally(() => {
    if (writes.get(key) === operation) writes.delete(key)
  })
  writes.set(key, operation)
  return operation
}
