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
  resumedPracticeId?: string | null
  reviewClaimId?: string | null
  day: number
  minutes: number
  status: string
  reason: string
}
export interface Plan {
  weekStart: string
  /** 生成/采用/恢复时间，旧数据可能为空。 */
  createdAt?: string
  dailyMinutes: number[]
  version: number
  engine: string
  explanation: string
  modelMessage?: string
  basis?: string[]
  timeEcho?: string
  requestedTopics?: string[]
  context?: string[]
  constraintNotice?: string
  temporaryBudget?: boolean
  tasks: Task[]
}
export interface Feedback {
  confirmedCause?: string | null
  confirmedTopic?: string | null
  checkedTarget?: boolean
  firstHelpAt?: number
  reviewClaimId?: string | null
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
}
export interface Proposal {
  applyBlockedReason?: string
  instruction: string
  id: string
  baseVersion: number
  plan: Plan
  reason: string
  engine: string
  modelMessage: string
  basis?: string[]
}
export interface PlanTemplate {
  id: string
  title: string
  description: string
  author: string
  authorId: number
  createdAt: string
  useCount: number
  topics: string[]
  level: number | null
  plan: Plan
  taskCount: number
  mine: boolean
  problemTitles?: Record<string, string>
}
/** 演示空间点击保存/采用后暂存的意图，登录后继续执行。 */
export type TemplateIntent =
  | { type: 'save' }
  | { type: 'use'; template: PlanTemplate }

export interface SyncJob {
  status: string
  message: string
  handle: string
  mode: string
  pages: number
  readCount: number
}
export interface DebugSample {
  input: string
  expected: string
  actual: string
}

export interface ProblemNote {
  sample?: DebugSample | null
  id: string
  problemId: string
  text: string
  topic: string
  createdAt: string
}

export interface PracticeSnapshot {
  finishedAt: number | null
  startedAt?: number
  problemId: string
  title?: string
  feedbackId?: string
  submissions?: { verdict: string; createdAt: number }[]
  reports?: {
    kind: string
    diagnosis: string
    nextCheck: string
    at: number
    findings?: { line: number; observation: string; nextCheck: string }[]
  }[]
}

export interface ProblemRun {
  problemId: string
  problem: Problem | null
  lastAt: number
  accepted: boolean
  errors: number
  trail: string[]
}

export interface PracticeEvidence {
  attempts: ProblemRun[]
  code: {
    analyzedAt: string
    files: number
    topics: { name: string; files: number }[]
    clues: { kind: string; file: string; line: number; observation: string; affectedFiles: number }[]
  } | null
}

export interface Workspace {
  practices?: Record<string, PracticeSnapshot>
  problemNotes?: Record<string, ProblemNote>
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
    newAcceptedCount?: number
    fishEarned?: number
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
export interface PetBalloonSkin {
  id: string
  name: string
  rankLabel: string
  unlockLevel: number
  unlocked: boolean
}
export interface PetStageInfo {
  stage: number
  name: string
  subtitle: string
  minLevel: number
  unlocked: boolean
}
export interface PetLog {
  action: 'earn' | 'feed' | string
  deltaFish: number
  deltaSnacks: number
  deltaStars: number
  deltaExp: number
  reason: string
  createdAt: string
}
export interface PetView {
  snacks: number
  stars: number
  fish: number
  totalFishEarned: number
  totalFishFed: number
  exp: number
  level: number
  levelExp: number
  nextLevelExp: number
  progress: number
  stage: number
  stageName: string
  stageSubtitle: string
  nextStageLevel: number | null
  energy: number
  theme: 'dark' | 'light'
  balloonColor: string
  lastFedAt: string
  rewardedCount: number
  balloonSkins: PetBalloonSkin[]
  stages: PetStageInfo[]
  recentLogs: PetLog[]
}
export interface AppState {
  todayAc: number
  revision: number
  workspace: Workspace
  username: string
  demo: boolean
  problems: Problem[]
  solvedIds: string[]
  aiConfigured: boolean
  aiSettings: { baseUrl: string; model: string; hasLocalKey: boolean; unreadable: boolean }
  syncJob: SyncJob
  topics: Topic[]
  catalogTotal: number
  cfSolvedIds: string[]
  pet?: PetView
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
  topic: string
  cause: string
  status: 'observing' | 'recurring' | 'improving' | 'stable' | 'recorded'
  reminder: string
  dueOn: string
  due: boolean
  problemCount: number
  practiceCount: number
  validations: number
  evidence: { feedbackId: string; problemId: string; code: string; createdAt: string; role: string; detail: string }[]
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

export interface RecallExample {
  id: string
  code: string
  createdOn: string
}
export interface ExampleSeed {
  input: string
  expected: string
  source: string
}
export interface RecallCard {
  input: string
  key: string
  token: string
  skill: string
  prompt: string
  options: string[]
  reason: string
}

export interface RecallResult {
  exampleId?: string
  input?: string
  key: string
  token: string
  day: string
  skill: string
  prompt: string
  picked: string
  answer: string
  explanation: string
  confident: boolean
  correct: boolean
}

export interface RecallTrack {
  feedbackId: string
  example: RecallExample | null
  key: string
  topic: string
  cause: string
  code: string
  problemId: string
  sourceDay: string
  diagnostic: boolean
  cue: string
  suggested: string
  paused: boolean
  retired: boolean
  dueOn: string
  lastDay: string
  lastState: 'sureRight' | 'unsureRight' | 'sureWrong' | 'unsureWrong' | ''
  streak: number
  validations: number
  transfer: 'verified' | 'repeated' | 'assisted' | ''
  transferCode: string
}

export interface RecallDeck {
  day: string
  done: number
  limit: number
  due: number
  cards: RecallCard[]
  recent: RecallResult[]
  tracks: RecallTrack[]
  stats: {
    count: number
    correct: number
    confidentWrong: number
    unsureRight: number
    transferred: number
    repeated: number
  }
}

export interface MemoryPayload {
  recall?: RecallDeck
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

export interface RatingBucket {
  rating: number
  accepted: number
  attempted: number
}

export interface DifficultyCell {
  independent: number
  assisted: number
  band: string
  minRating: number
  solved: number
  attempted: number
}

export interface AreaDifficultyRow {
  area: string
  cells: DifficultyCell[]
  totalSolved: number
}

export interface ActivityDay {
  date: string
  cfSubmissions: number
  cfAccepted: number
  reviews: number
}

export interface UpsolvingItem {
  problem: Problem | null
  problemId: string
  attempts: number
  lastVerdict: string
  lastSubmittedAt: number
  inPlan: boolean
}

export interface ProfileModel {
  pendingConfirmation: number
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
  cfRatingBuckets?: RatingBucket[]
  activityHeatmap?: ActivityDay[]
  areaDifficultyMatrix?: AreaDifficultyRow[]
  currentStreak?: number
  activeDays90?: number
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
