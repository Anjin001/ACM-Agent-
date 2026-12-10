## 变更说明
- 关联 Issue / 需求编号：`#__` / `AC__`
- 变更摘要：

## 验证检查清单
- [ ] `npm test` 与 `npm run build` 通过（`frontend/`）
- [ ] `mvn -f backend/pom.xml verify` 全部通过（`backend/`）
- [ ] 新增表结构通过版本化 SQL 迁移（`db/migration/`），未破坏既有 SQLite 库
- [ ] 未提交个人 API Key、本地数据库文件或临时构建产物
