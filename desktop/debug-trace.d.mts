import type { RunnerResponse, RunnerSample, StressTestResponse } from '../frontend/src/desktop'

/** No program text or test I/O is put into an event. Line numbers are one-based. */
export interface Patch { kind: string; before: number; after: number }
export interface TraceEvent {
  id: string
  source: 'samples' | 'pair' | 'editor'
  result: 'pass' | 'edit' | 'wa' | 'tle' | 're'
  patches: Patch[]
  total: number
  first: number
  difference: '' | 'less' | 'more' | 'short' | 'long' | 'unequal' | 'wrap32' | 'oneLess' | 'oneMore'
  suite: string
}

export function detectEdits(before: string, after: string, language?: string): Patch[]
export function editSignal(patches: Patch[]): TraceEvent | null
export function sampleSignal(res: RunnerResponse, tests: RunnerSample[], patches: Patch[], limit: number): Promise<TraceEvent | null>
export function pairSignal(res: StressTestResponse, patches: Patch[]): TraceEvent | null
