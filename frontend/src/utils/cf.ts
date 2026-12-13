export interface RankStyle {
  label: string
  short: string
  color: string
  bg: string
  border: string
}

export function cfRank(rating: number | null | undefined): RankStyle {
  if (rating == null || rating <= 0) {
    return { label: '未评级', short: 'Unrated', color: '#64748b', bg: '#f1f5f9', border: '#e2e8f0' }
  }
  if (rating < 1200) {
    return { label: 'Newbie', short: '灰名', color: '#64748b', bg: '#f1f5f9', border: '#cbd5e1' }
  }
  if (rating < 1400) {
    return { label: 'Pupil', short: '绿名', color: '#15803d', bg: '#ecfdf5', border: '#a7f3d0' }
  }
  if (rating < 1600) {
    return { label: 'Specialist', short: '青名', color: '#0e7490', bg: '#ecfeff', border: '#a5f3fc' }
  }
  if (rating < 1900) {
    return { label: 'Expert', short: '蓝名', color: '#2563eb', bg: '#eff6ff', border: '#bfdbfe' }
  }
  if (rating < 2100) {
    return { label: 'Candidate Master', short: '紫名', color: '#9333ea', bg: '#faf5ff', border: '#e9d5ff' }
  }
  if (rating < 2400) {
    return { label: 'Master', short: '橙名', color: '#d97706', bg: '#fffbeb', border: '#fde68a' }
  }
  return { label: 'Grandmaster', short: '红名', color: '#dc2626', bg: '#fef2f2', border: '#fecaca' }
}

export function verdictInfo(verdict: string): { code: string; label: string; tone: 'ok' | 'wa' | 'tle' | 'err' | 'muted' } {
  switch (verdict) {
    case 'OK':
      return { code: 'AC', label: '通过', tone: 'ok' }
    case 'WRONG_ANSWER':
      return { code: 'WA', label: '答案错误', tone: 'wa' }
    case 'TIME_LIMIT_EXCEEDED':
      return { code: 'TLE', label: '运行超时', tone: 'tle' }
    case 'MEMORY_LIMIT_EXCEEDED':
      return { code: 'MLE', label: '内存超限', tone: 'tle' }
    case 'RUNTIME_ERROR':
      return { code: 'RE', label: '运行错误', tone: 'err' }
    case 'COMPILATION_ERROR':
      return { code: 'CE', label: '编译错误', tone: 'muted' }
    default:
      return { code: verdict || '—', label: verdict || '未知', tone: 'muted' }
  }
}

export function daysUntil(dateStr?: string | null): number | null {
  if (!dateStr) return null
  const target = new Date(`${dateStr}T00:00:00`)
  if (Number.isNaN(target.getTime())) return null
  const now = new Date()
  const today = new Date(now.getFullYear(), now.getMonth(), now.getDate())
  return Math.ceil((target.getTime() - today.getTime()) / 86400000)
}

export function formatRelativeEpoch(epochSec: number): string {
  const diffDays = Math.floor((Date.now() / 1000 - epochSec) / 86400)
  if (diffDays <= 0) return '今天'
  if (diffDays === 1) return '昨天'
  if (diffDays < 30) return `${diffDays} 天前`
  return new Intl.DateTimeFormat('zh-CN', { month: 'short', day: 'numeric' }).format(new Date(epochSec * 1000))
}
