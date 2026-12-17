export interface ToolchainInfo {
  available: boolean
  command: string
  version: string
  label: string
}

export interface ToolchainsReport {
  cpp: ToolchainInfo
  python: ToolchainInfo
  java: ToolchainInfo
}

export interface RunnerSample {
  input: string
  expected: string
}

export interface RunnerCaseResult {
  index: number
  verdict: 'AC' | 'WA' | 'TLE' | 'RE' | 'DONE'
  elapsedMs: number
  exitCode: number
  actual: string
  expected: string
  stderr: string
}

export interface RunnerResponse {
  ok: boolean
  stage: 'validate' | 'toolchain' | 'compile' | 'done'
  compileMs?: number
  compilerError?: string
  allPassed?: boolean
  passedCount?: number
  uncheckedCount?: number
  totalCount?: number
  message: string
  results: RunnerCaseResult[]
}

export interface StressHackCase {
  round: number
  verdict: 'WA' | 'TLE' | 'RE'
  input: string
  expected: string
  actual: string
  stderr: string
  elapsedMs: number
}

export interface StressTestResponse {
  ok: boolean
  stage: 'validate' | 'toolchain' | 'compile' | 'generator' | 'brute' | 'hacked' | 'done'
  failedRole?: string
  allPassed?: boolean
  compileMs?: number
  compilerError?: string
  executedRounds: number
  passedRounds: number
  totalRounds: number
  maxElapsedMs?: number
  avgElapsedMs?: number
  message: string
  hackCase?: StressHackCase | null
}

export interface CapturedProblem {
  practiceTaskId?: string
  practiceUsername?: string
  id?: string
  source?: string
  code: string
  name: string
  group?: string
  url?: string
  timeLimit?: number
  memoryLimit?: number
  tests?: RunnerSample[]
  codeText?: string
  capturedAt?: string
  detectedAt?: string
}

export interface CompanionStatus {
  port: number
  listening: boolean
  error?: string
  recent: CapturedProblem[]
}

export interface PickedCodeFile {
  path: string
  name: string
  content: string
  language: 'cpp' | 'python' | 'java'
}

export interface DesktopNavigateAction {
  type: 'drawer' | 'view' | 'refresh-state' | 'refresh-pet' | 'diagnosis'
  diagnosis?: { username: string; problemId: string; taskId: string }
  drawer?: 'upsolving' | 'runner' | 'coach' | 'templates' | 'settings'
  view?: 'home' | 'library' | 'ability'
  problem?: CapturedProblem
}

export interface XunlianDesktopBridge {
  isDesktop?: boolean
  platform?: string
  minimize?: () => void
  toggleMaximize?: () => void
  close?: () => void
  isMaximized?: () => Promise<boolean>
  onMaximizedChange?: (handler: (maximized: boolean) => void) => () => void

  togglePet?: () => void
  getPetVisible?: () => Promise<boolean>
  onPetVisibilityChange?: (handler: (visible: boolean) => void) => () => void
  openSpotlight?: () => void
  getSpotlightShortcut?: () => Promise<string>
  notifyEvent?: (event: { type: string; text?: string; fishEarned?: number; pet?: unknown }) => void

  getToolchains?: () => Promise<ToolchainsReport>
  runSamples?: (req: {
    language: 'cpp' | 'python' | 'java'
    code: string
    tests: RunnerSample[]
    timeLimitMs?: number
  }) => Promise<RunnerResponse>
  runStressTest?: (req: {
    language: 'cpp' | 'python'
    generatorCode: string
    bruteCode: string
    solutionCode: string
    rounds?: number
    timeLimitMs?: number
  }) => Promise<StressTestResponse>
  pickCodeFile?: () => Promise<PickedCodeFile | null>
  readCodeFile?: (filePath: string) => Promise<{ path: string; content: string } | null>
  watchCodeFile?: (filePath: string) => Promise<{ watching: boolean; path: string; error?: string }>
  unwatchCodeFile?: () => Promise<{ watching: boolean }>
  onWatchedFileChanged?: (
    handler: (payload: { path: string; name: string; content: string; updatedAt: string }) => void,
  ) => () => void

  getCompanionStatus?: () => Promise<CompanionStatus>
  simulateCompanion?: () => Promise<CapturedProblem>
  onCompanionProblem?: (handler: (problem: CapturedProblem) => void) => () => void
  onClipboardProblem?: (handler: (problem: CapturedProblem) => void) => () => void
  onNavigateAction?: (handler: (action: DesktopNavigateAction) => void) => () => void
}

declare global {
  interface Window {
    xunlianDesktop?: XunlianDesktopBridge
  }
}
