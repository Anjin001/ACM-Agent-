# ACM 平台「效用」增强与个性化能力发展优化方案

> 目标：在现有「循练编程与算法成长平台」上，补齐 **训练效用的度量、归因与反馈闭环**，让系统不只是"会排题"，而是能回答"这样练有没有用、为什么、下一步怎么更有效"，并据此做更个性化的能力发展支持。
>
> 现状基线：平台已具备 CF 同步、能力画像（`ProfileModeler`）、教练记忆（`CoachMemory`/`MemoryStore`）、周计划与调整（`Planner`/`AiCoach`）、限时短测（`AssessmentService`）、理解题诊断与代码审查。缺口在于：**效用没有被显式建模，AI 教练的个性化输入偏"结果画像"而非"效用与进步趋势"。**

---

## 一、现状诊断：效用在哪儿断了

| 环节 | 已有能力 | 效用缺口 |
| --- | --- | --- |
| 度量 | 记录 outcome（独立/题解/卡住）、用时、错因 | 只有"单题快照"，没有"进步斜率""掌握度""遗忘曲线""练习效价" |
| 归因 | 错因抽取（`AbilityDetails.mistakes`） | 归因到"错因标签"，未归因到"哪个练习动作带来了进步" |
| 反馈 | 计划带 basis、画像有证据链 | 没有"本次训练效用"的回执；用户看不到投入产出 |
| 个性化 | `AiCoach.refine` 输入 profile/weaknesses/memory | 缺少"进步趋势、近期效用、遗忘风险、最优难度带"等个性化信号 |
| 排题 | 难度 ±200、专题匹配、用时校准 | 没有"最优挑战区间（ZPD）""间隔重复""效用最大化选题" |

一句话：**系统在"记录与排期"上做得好，在"效用闭环"上是断的。** 本方案分三档补齐。

---

## 二、优化内容（按优先级分三档）

### P0 · 效用度量与回执（让"有没有用"可量化）

**1. 训练效用评分（Training Utility Score, TUS）**

在 `ProfileModeler` 或新增 `UtilityModeler` 中，为每次反馈计算单题效用，并聚合为专题/全局效用趋势。

单题效用公式（可解释、无外部依赖）：

```
效用 = 掌握度增益 + 难度效价 − 成本惩罚
掌握度增益 = outcome 映射（independent=1.0 / editorial=0.4 / stuck=0.15）
难度效价 = 题目 rating 相对当前训练等级的"最近发展区命中度"
            （|rating − level| 越小越接近 ZPD，效价越高）
成本惩罚 = 实际用时相对估计用时的超支比例（用时越长，单位效用越低）
```

产出（新增到 `ProfileModel`）：
- `utility.trend`：按周聚合的效用序列（进步斜率）
- `utility.perTopic`：每个专题的效用/样本数
- `utility.slope`：近 N 周独立完成率与效用的变化方向（↑持平↓）

**2. 效用回执（Utility Receipt）**

反馈提交后（`POST /feedback` 返回的 `state` 里），前端在任务完成处展示一条"本次效用回执"，例如：
- "本专题本周效用 +0.32，独立完成率由 40% → 55%，建议下一题难度上探 100 分。"
- 让用户明确感知"练这一题到底值不值"。

---

### P1 · 个性化能力发展信号（把效用喂给 AI 教练）

**3. 最优挑战区间（ZPD 难度带）替代固定 ±200**

现状 `Planner.candidates` 用 `Math.abs(rating − target) <= 200` 一刀切。改为**基于画像的自适应带宽**：

- 独立完成率高的专题 → 带宽上移（如 +100~+300），主动加难；
- 反复卡住/参考题解的专题 → 带宽下移（如 −200~0），补基础；
- 样本不足 → 维持默认 ±200。

实现点：`Planner.candidates` 里把固定 200 换成 `zpdBandwidth(workspace, topic)`。

**4. 间隔重复与遗忘风险（Spaced Repetition / Decay）**

- 为每个"曾通过但久未练"的专题计算遗忘风险（自上次通过日期 + 难度权重）；
- 在周计划里混入 1 道"复习题"（低风险优先级高于新题），reason 写明"距离上次通过已 N 天，安排巩固"；
- 复用 `AbilityDetails.details` 里的 recent/previous 分窗，补一个 `lastAcceptedAt` 维度即可。

**5. 效用信号进 AI 上下文（`AiCoach.refine`）**

在 `refine` 的 `context` 里新增（当前只有 profileSummary/weaknesses/memory）：

```java
context.put("utilityTrend", ...);      // 近 4 周效用趋势与斜率
context.put("zpdBand", ...);           // 各专题当前 ZPD 难度带
context.put("decayRisk", ...);         // 遗忘风险专题列表
context.put("mastery", ...);           // 各专题掌握度（0~1）与样本置信度
```

并在 system prompt 中补充："优先安排 ZPD 难度带内的题；对遗忘风险高的专题安排复习；说明每个安排如何针对学员近期效用趋势。"

---

### P2 · 效用驱动的闭环与长期评价

**6. 训练效果长期评价（Learning Effect）**

- 新增 `learning_effect` 维度：对比"进入专题训练前 30 天 vs 之后 30 天"的 CF 通过率、通过题难度分布变化；
- 在能力画像页新增"成长曲线"区块（周效用折线 + 独立完成率折线），复用现有 `bucket`/`topic` 数据结构做时间切片。

**7. 计划级别的效用预测与复盘对齐**

- 生成计划时给出"预期效用"（按候选题目难度与学员 ZPD 的命中度求和）；
- 周末复盘时对比"预期 vs 实际效用"，作为下一周计划的 basis，形成完整闭环。

**8. 效用归因（把进步归到具体动作）**

- 当某专题效用显著上升时，追溯是哪类动作（独立练习/复盘/复习/短测）贡献最大；
- 写入教练记忆（`observations`，kind 新增 `utility_gain`），让 AI 在后续方案中能引用"上周做 X 带来 Y 进步"。

---

## 三、落地改动清单（映射到现有代码）

| # | 改动文件 | 内容 | 档位 |
| --- | --- | --- | --- |
| 1 | `ProfileModeler.java` | 新增 `utilityTrend`/`perTopicUtility`/`slope` 计算 | P0 |
| 2 | `Models.java` | `ProfileModel` 增 `utility` 字段；`Workspace`/`Observation.kind` 增 `utility_gain` | P0/P2 |
| 3 | `CoachController.java` | `POST /feedback` 返回带效用回执；新增 `GET /profile/utility` 接口 | P0 |
| 4 | `Planner.java` | `candidates` 用 `zpdBandwidth` 替换固定 ±200；混入复习题 | P1 |
| 5 | `AiCoach.java` | `refine` context 增效用/ZPD/遗忘风险信号；同步更新 system prompt | P1 |
| 6 | `MemoryStore`/`CoachMemory` | 支持 `utility_gain` 观察与遗忘风险记录 | P2 |
| 7 | `CapabilityProfile.vue` | 新增"效用回执 + 成长曲线"展示区块 | P0/P2 |
| 8 | `docs/验收记录.md` | 补效用功能的验收条目 | 收尾 |

---

## 四、实施顺序与验证

1. **P0 先做**：效用评分 + 回执，可在不引入 AI 的情况下独立上线，立竿见影地让用户看到"效用"。
2. **P1 接 AI**：ZPD 带宽 + 间隔重复 + 效用信号进 `AiCoach`，这是"个性化能力发展"的核心增量。
3. **P2 收闭环**：长期评价、预期/实际对齐、效用归因，让系统从"排题器"变成"成长教练"。

验证方式：沿用 `CoachFlowTest` + `scripts/smoke.mjs` 的既有流程，新增针对效用的断言（效用字段存在、ZPD 带宽随画像变化、复习题正确混入、AI context 含新信号）。
