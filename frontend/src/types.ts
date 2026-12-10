export interface Profile {
  name: string
  handle: string
  competitionDate: string
  achievements: string
  goal: string
  topics: string[]
  level: number
  manualLevel: boolean
  dailyMinutes: number[]
}
export interface Problem {
  id: string
  platform: 'CF' | 'LG'
  code: string
  title: string
  url: string
  tags: string[]
  rating: number | null
  difficulty: string
  minutes: number
  provenance: string
  sourceTags: string[]
  minLevel: number
  maxLevel: number
}
export interface Task {
  id: string
  problemId: string
  day: number
  minutes: number
  status: string
  reason: string
}
export interface Plan {
  weekStart: string
  dailyMinutes: number[]
  version: number
  engine: string
  explanation: string
  modelMessage?: string
  basis?: string[]
  timeEcho?: string
  tasks: Task[]
}
export interface Feedback {
  id: string
  taskId: string
  problemId: string
  outcome: string
  minutes: number
  note: string
  createdAt: string
  causes?: string[]
  editorialNotes?: string
  mistakeNote?: string
  hintLevelUsed?: number
}
export interface Proposal {
  id: string
  baseVersion: number
  plan: Plan
  reason: string
  engine: string
  modelMessage: string
  basis?: string[]
}
export interface SyncJob {
  status: string
  message: string
  handle: string
  mode: string
  pages: number
  readCount: number
}
export interface Workspace {
  profile: Profile
  plan: Plan | null
  feedback: Feedback[]
  history: Plan[]
  proposal: Proposal | null
  sync: {
    handle: string
    syncedAt: string | null
    submissionCount: number
    solvedCount: number
    truncated: boolean
    rating: number | null
    fullHistory: boolean
    lastFullSyncAt: string | null
    lastSubmissionId: number
  }
  learningHints: Record<string, number>
  assessments: Assessment[]
  challenges: ChallengeResult[]
}

export interface AssessmentItem {
  questionId: string
  topic: string
  chosen: number
  answer: number
  correct: boolean
  hintLevel: number
  explanation: string
}
export interface Assessment {
  id: string
  route: string
  correct: number
  total: number
  createdAt: string
  items: AssessmentItem[]
  suggestedTopics: string[]
}
export interface ChallengeResult {
  id: string
  challengeId: string
  numbers: number[]
  target: number | null
  buggyOutput: string
  referenceOutput: string
  counterexample: boolean
  correctFix: boolean
  explanation: string
  createdAt: string
}
export interface AppState {
  revision: number
  workspace: Workspace
  username: string
  demo: boolean
  demoIsolated?: boolean
  handleVerified?: boolean
  problems: Problem[]
  solvedIds: string[]
  aiConfigured: boolean
  aiSettings: { baseUrl: string; model: string; hasLocalKey: boolean; unreadable: boolean }
  syncJob: SyncJob
  topics: Topic[]
  catalogTotal: number
  cfSolvedIds: string[]
}

export interface Topic {
  name: string
  category: string
  summary: string
  prerequisites: string[]
  steps: string[]
  examples: string[]
}
export interface ProblemRow {
  problem: Problem
  completion: string
  firstAcceptedAt: number | null
  lastAcceptedAt: number | null
  acceptedSubmissions: number
}
export interface ProblemPage {
  items: ProblemRow[]
  total: number
  page: number
  pageSize: number
  pages: number
}

export interface Observation {
  id: string
  kind: 'goal' | 'error_pattern' | 'code_issue' | 'strength' | 'constraint' | string
  statement: string
  detail: string | null
  sourceType: 'feedback' | 'review' | 'profile' | 'sync' | 'manual' | string
  sourceId: string | null
  weight: number
  active: boolean
  createdAt: string
  updatedAt: string
}

export interface MemoryEvent {
  id: string
  type: string
  summary: string
  createdAt: string
}

export interface MemoryPayload {
  observations: Observation[]
  events: MemoryEvent[]
}

export interface Evidence {
  problemId: string
  code: string
  title: string
  outcome: string
  minutes: number
  estimate: number
  date: string
  tags: string[]
}

export interface TopicStat {
  name: string
  level: number | null
  samples: number
  independent: number
  editorial: number
  stuck: number
  independentRate: number
  avgRating: number | null
  avgMinutes: number
  avgEstimate: number
  bias: number
  evidence: Evidence[]
}

export interface BucketStat {
  label: string
  minRating: number | null
  maxRating: number | null
  attempts: number
  independent: number
  rate: number
}

export interface AbilityArea {
  name: string
  topics: string[]
  level: number | null
  samples: number
  independent: number
  codeforcesAttempted: number
  codeforcesAccepted: number
  cfReferenceLevel: number | null
}

export interface UtilityPoint {
  problemId: string
  topic: string
  gain: number
  valence: number
  cost: number
  utility: number
  outcome: string
  minutes: number
  estimate: number
  createdAt: string
}

export interface TopicUtility {
  name: string
  totalUtility: number
  samples: number
  avgUtility: number
  slope: number
}

export interface UtilityBucket {
  weekStart: string
  samples: number
  utility: number
  independentRate: number
}

export interface UtilitySummary {
  totalUtility: number
  samples: number
  avgUtility: number
  slope: number
  points: UtilityPoint[]
  trend: UtilityBucket[]
  topics: TopicUtility[]
  receipt: string
}

export interface ProfileModel {
  abilityAreas: AbilityArea[]
  skillGroups: { name: string; skills: { name: string; recent: number; recentIndependent: number; previous: number; previousIndependent: number; accepted: number; source: string }[] }[]
  recurringMistakes: { name: string; count: number; lastProblem: string; lastNote: string; reminder: string }[]
  codeforcesCoverage: { topic: string; attempted: number; accepted: number }[]
  codeforcesCoverageTruncated: boolean
  timedEvidence: { problemId: string; title: string; status: string; submissions: number; firstAcceptedSeconds: number | null; assessedAt: number }[]
  topics: TopicStat[]
  buckets: BucketStat[]
  samples: number
  independentRate: number
  trainedMinutes: number
  strengths: string[]
  weaknesses: string[]
  summary: string
  engine: string
  basis: string[]
  utility?: UtilitySummary | null
}

export interface ReviewedFile {
  name: string
  lines: number
  chars: number
}

export interface ReviewFinding {
  file: string
  line: number
  severity: 'high' | 'medium' | 'low' | string
  kind: string
  message: string
  suggestion: string
  excerpt: string
}

export interface CodeReview {
  id: string
  taskId: string | null
  problemId: string | null
  problemTitle: string | null
  engine: string
  createdAt: string
  files: ReviewedFile[]
  findings: ReviewFinding[]
  summary: string
  high: number
  medium: number
  low: number
}

export interface CfVerification {
  handle: string
  verified: boolean
  token: string | null
  problemId: string | null
  problemUrl: string | null
  instruction?: string
  expiresAt: string | null
  verifiedAt: string | null
  message?: string
}

export interface JudgeStatus {
  available: boolean
  compiler: string
  version: string
  standard: string
  localhostOnly: boolean
}

export interface JudgeCaseInput {
  input: string
  expectedOutput: string
}

export interface JudgeCaseResult {
  caseNumber: number
  verdict: string
  stdout: string
  stderr: string
  timeMs: number
  exitCode: number | null
  message: string
  outputTruncated: boolean
}

export interface JudgeRunResult {
  verdict: string
  compileOutput: string
  cases: JudgeCaseResult[]
  maxTimeMs: number
  passedCount: number
  totalCount: number
}

export interface StressResult {
  verdict: string
  roundsCompleted: number
  totalRounds: number
  failedProgram?: string
  compileOutput?: string
  failingInput?: string
  bruteOutput?: string
  fastOutput?: string
  fastTimeMs?: number
  bruteTimeMs?: number
  diagnosis?: string
  engine?: string
}

export interface JudgeHistoryEntry {
  id: string
  mode: string
  problemId: string | null
  taskId: string | null
  verdict: string
  summary: string
  elapsedMs: number
  createdAt: string
}

export interface HintLevel {
  level: number
  title: string
  content: string | null
  unlockedAt?: string
}

export interface HintState {
  problemId: string
  problemTitle: string
  maxLevelUnlocked: number
  levels: HintLevel[]
  outcomeCap: string
  engine: string
}

export interface ReviewItem {
  problem: Problem
  stage: number
  intervalDays: number
  dueAt: string
  overdueDays: number
  lastOutcome: string
  causes: string[]
  note: string
  reviewCount: number
  status: string
}

export interface ReviewDue {
  dueCount: number
  upcomingCount: number
  masteredCount: number
  dueItems: ReviewItem[]
  upcomingItems: ReviewItem[]
}

export interface ReviewMistakes {
  causeCounts: Record<string, number>
  items: ReviewItem[]
}

export interface ContestPreset {
  mode: string
  title: string
  durationMinutes: number
  count: number
}

export interface ContestProblem {
  problem: Problem
  wrongAttempts: number
  solved: boolean
  solvedAtSeconds: number | null
  penaltyMinutes: number
  note: string
  source: string | null
  attemptTimes: number[]
}

export interface TimeAllocation {
  problemId: string
  title: string
  minutes: number
  solvedAtSeconds: number | null
  solved: boolean
}

export interface ContestDto {
  id: string
  title: string
  category: string
  durationMinutes: number
  startedAt: number
  endsAt: number
  finishedAt: number | null
  status: string
  problems: ContestProblem[]
  solvedCount: number
  totalPenaltyMinutes: number
  estimatedPerformance: number | null
  timeAllocation: TimeAllocation[]
  bottlenecks: string[]
  followUpTopics: string[]
  debrief: string | null
}

export interface ContestsPayload {
  active: ContestDto | null
  history: ContestDto[]
  presets: ContestPreset[]
}

export interface AtCoderEntry {
  submissionId: number
  problemId: string
  contestId: string
  title: string
  verdict: string
  submittedAt: number
  difficulty: number | null
  url: string
}

export interface AtCoderOverview {
  handle: string
  syncedAt: string | null
  submissionCount: number
  solvedCount: number
  recentSolved: AtCoderEntry[]
}

export interface GrowthReport {
  period: string
  generatedAt: string
  learnerName: string
  trainingLevel: number
  solvedCount: number
  cfSolvedTotal: number
  atcoderSolvedTotal: number
  trainedMinutes: number
  independentRate: number
  utilityDelta: number
  utilityTrend: UtilityBucket[]
  topicRadar: { area: string; level: number | null; independentRate: number; samples: number }[]
  mistakeSummary: {
    causeCounts: Record<string, number>
    recurringMistakes: { name: string; count: number; lastProblem: string; lastNote: string; reminder: string }[]
  }
  reviewStats: { dueCount: number; masteredCount: number }
  highlights: string[]
  nextFocus: string[]
  coachSummary: string
  markdown: string
}

export interface TeamSummary {
  id: string
  name: string
  inviteCode: string
  description: string
  myRole: string
  memberCount: number
}

export interface TeamMember {
  userId: number
  name: string
  handle: string
  handleVerified: boolean
  role: string
  joinedAt: string
}

export interface TeamLeader {
  userId: number
  name: string
  handle: string
  handleVerified: boolean
  solvedCount: number
  weeklyMinutes: number
  avgUtility: number
  independentRate: number
}

export interface TeamHeatmapRow {
  userId: number
  name: string
  levels: Record<string, number | null>
}

export interface TeamAssignment {
  id: string
  title: string
  description: string
  dueDate: string | null
  problems: Problem[]
  completionByMember: Record<string, number>
}

export interface TeamDetail {
  id: string
  name: string
  inviteCode: string
  description: string
  myRole: string
  members: TeamMember[]
  leaderboard: TeamLeader[]
  heatmapTopics: string[]
  heatmap: TeamHeatmapRow[]
  assignments: TeamAssignment[]
}

export interface AgentToolCall {
  tool: string
  reason: string
  summary: string
}

export interface AgentReply {
  answer: string
  engine: string
  toolCalls: AgentToolCall[]
  suggestedProblems: Problem[]
  suggestedActions: string[]
}
