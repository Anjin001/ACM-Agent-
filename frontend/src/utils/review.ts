import type { Feedback, PetView, ProfileModel, UpsolvingItem } from '../types'

export const QUICK_MISTAKES = [
  '边界条件 / 特判遗漏',
  '时间复杂度超限 (TLE)',
  '读题漏看约束条件',
  '算法模型 / 状态转移卡壳',
  '多测未清空 / 数组越界',
  '整数溢出未开 long long',
] as const

export function outcomeLabel(outcome: string): string {
  switch (outcome) {
    case 'independent':
      return '独立完成'
    case 'editorial':
      return '参考题解'
    case 'assisted':
      return '有帮助通过'
    case 'synced':
      return 'CF 已通过'
    case 'unverified':
      return '已通过（待确认独立性）'
    default:
      return '仍在探索'
  }
}

export interface AchievementBadge {
  id: string
  icon: string
  title: string
  desc: string
  unlocked: boolean
  progress: string
}

export function computeAchievements(input: {
  streak: number
  solvedCount: number
  feedback: Feedback[]
  upsolving: UpsolvingItem[]
  model: ProfileModel | null
  pet: PetView | null
}): AchievementBadge[] {
  const independentCount = input.feedback.filter((f) => f.outcome === 'independent').length
  const totalReviews = input.feedback.length
  const maxRatingBucket = (input.model?.cfRatingBuckets || [])
    .filter((b) => b.accepted > 0)
    .reduce((max, b) => Math.max(max, b.rating), 0)
  const level = input.pet?.level ?? 1

  return [
    {
      id: 'first-review',
      icon: '📝',
      title: '首次复盘留痕',
      desc: '完成第 1 条有效训练复盘',
      unlocked: totalReviews >= 1,
      progress: `${Math.min(totalReviews, 1)}/1`,
    },
    {
      id: 'independent-3',
      icon: '🎯',
      title: '独立破题手',
      desc: '累计独立 AC 3 道训练任务',
      unlocked: independentCount >= 3,
      progress: `${Math.min(independentCount, 3)}/3`,
    },
    {
      id: 'streak-7',
      icon: '🔥',
      title: '七日不断电',
      desc: '保持连续 7 天活跃打卡',
      unlocked: input.streak >= 7,
      progress: `${Math.min(input.streak, 7)}/7天`,
    },
    {
      id: 'upsolving-zero',
      icon: '🧹',
      title: '补题清零达人',
      desc: '有 CF 通过记录且当前无待补遗留题',
      unlocked: input.solvedCount > 0 && input.upsolving.length === 0,
      progress: input.upsolving.length === 0 ? (input.solvedCount > 0 ? '已清零' : '待同步') : `剩 ${input.upsolving.length} 题`,
    },
    {
      id: 'rating-1600',
      icon: '⚡',
      title: '突破 1600 门槛',
      desc: '在 CF 攻克至少 1 道 1600+ 难度题',
      unlocked: maxRatingBucket >= 1600,
      progress: maxRatingBucket > 0 ? `最高 ${maxRatingBucket}` : '待同步',
    },
    {
      id: 'pet-evolve',
      icon: '👑',
      title: '毛怪进化伙伴',
      desc: '将毛怪投喂升级至 Lv.3 以上',
      unlocked: level >= 3,
      progress: `Lv.${level}/3`,
    },
  ]
}
