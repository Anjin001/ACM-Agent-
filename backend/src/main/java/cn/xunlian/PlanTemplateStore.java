package cn.xunlian;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Objects;

import static cn.xunlian.Models.PlanTemplate;

/** 方案库：学员保存的训练方案模板，所有账号可见、可按作者本人删除。 */
@Repository
public class PlanTemplateStore {
    private final JdbcTemplate db;
    private final ObjectMapper json;

    public PlanTemplateStore(JdbcTemplate db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    /** 全部方案，最近保存的在前。展示字段在读取时回填，不依赖写入方。 */
    public List<PlanTemplate> list() {
        return db.query("SELECT * FROM plan_templates ORDER BY created_at DESC, id DESC", (rs, row) -> {
            PlanTemplate item = new PlanTemplate();
            item.id = rs.getString("id");
            item.title = rs.getString("title");
            item.description = rs.getString("description");
            item.authorId = rs.getLong("author_id");
            item.author = rs.getString("author");
            item.createdAt = rs.getString("created_at");
            item.useCount = rs.getInt("use_count");
            item.topics = decodeTopics(rs.getString("topics"));
            Integer level = (Integer) rs.getObject("level");
            item.level = level;
            item.plan = decode(rs.getString("plan"), Models.Plan.class);
            item.taskCount = item.plan != null && item.plan.tasks != null ? item.plan.tasks.size() : 0;
            return item;
        });
    }

    public PlanTemplate find(String id) {
        return list().stream().filter(item -> item.id.equals(id)).findFirst().orElse(null);
    }

    public void insert(PlanTemplate item) {
        db.update("INSERT INTO plan_templates(id,author_id,author,title,description,topics,level,plan,use_count,created_at) VALUES(?,?,?,?,?,?,?,?,?,?)",
                item.id, item.authorId, item.author, item.title, item.description,
                encode(item.topics), item.level, encode(item.plan), item.useCount, item.createdAt);
    }

    /** 只允许作者本人删除，避免误删他人共享的方案。 */
    public boolean delete(String id, long authorId) {
        return db.update("DELETE FROM plan_templates WHERE id=? AND author_id=?", id, authorId) == 1;
    }

    public void incrementUse(String id) {
        db.update("UPDATE plan_templates SET use_count=use_count+1 WHERE id=?", id);
    }

    private String encode(Object value) {
        try { return json.writeValueAsString(value); }
        catch (Exception ex) { throw new IllegalStateException("无法保存方案", ex); }
    }

    private <T> T decode(String payload, Class<T> type) {
        try { return json.readValue(payload, type); }
        catch (Exception ex) { throw new IllegalStateException("无法读取方案", ex); }
    }

    private List<String> decodeTopics(String payload) {
        if (payload == null || payload.isBlank()) return List.of();
        try {
            List<String> topics = json.readValue(payload, new TypeReference<List<String>>() {});
            return topics == null ? List.of() : topics.stream().filter(Objects::nonNull).toList();
        } catch (Exception ex) { throw new IllegalStateException("无法读取方案专题", ex); }
    }
}
