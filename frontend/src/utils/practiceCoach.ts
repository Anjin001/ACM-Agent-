// These are the actual requests used in the practice UI. The HTTP smoke test imports
// this module as well, so that testing a second, correct URL cannot hide a broken button.
type Post = <T>(path: string, method: 'POST', body: object) => Promise<T>
export type ObstacleKind = 'idea' | 'WA' | 'TLE'

export function practiceMinutes(seconds: number, manual: number | '' | null): number | '' {
  if (manual !== null) return manual
  return Math.max(1, Math.min(600, Math.ceil(seconds / 60)))
}

// A verdict and a statement about help are separate facts. An unfinished
// attempt without help cannot be presented as an independent solve.
export function practiceLabels(p: { verdict?: string; source?: string; assistance?: string }) {
  const passed = p.verdict === 'accepted'
  const ambiguous = p.source === 'ambiguous'
  const result = ambiguous ? 'AC 归属待确认'
    : passed ? (p.source === 'codeforces' ? '已通过（CF）' : '已通过（自报）')
      : p.verdict === 'not_passed' ? '未通过' : '结果待确认'
  const help = p.assistance === 'used' ? '使用过帮助'
    : p.assistance !== 'none' ? '帮助情况待确认'
      : passed && !ambiguous ? '独立完成' : '未使用帮助'
  return { result, help, passed: passed && !ambiguous }
}

export function practiceCoach<View, Analysis, Draft>(base: string, request: Post) {
  return {
    hint(kind: ObstacleKind, shown: number) {
      return request<View>(base + '/hints', 'POST', { kind, shown })
    },
    explain() {
      // Statement explanations need no editor content or private draft.
      return request<Analysis>(base + '/analysis', 'POST', { kind: 'statement', useModel: true })
    },
    analyze(kind: ObstacleKind, obstacle: string, code: string, useModel: boolean) {
      return request<Analysis>(base + '/analysis', 'POST', { kind, obstacle, code, useModel })
    },
    follow(parentReportId: string, question: string, attachedCode?: string) {
      return request<Analysis>(base + '/analysis', 'POST', {
        parentReportId, obstacle: question, useModel: true,
        ...(attachedCode ? { code: attachedCode } : {}),
      })
    },
    draft(useModel: boolean) {
      return request<Draft>(base + '/review-draft', 'POST', { useModel })
    },
  }
}
