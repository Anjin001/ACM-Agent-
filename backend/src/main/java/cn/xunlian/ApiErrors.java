package cn.xunlian;

import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import java.util.Map;
import org.sqlite.SQLiteException;

@RestControllerAdvice
public class ApiErrors {
    // Spring can wrap lock contention at transaction start or during a statement.
    @ExceptionHandler(SQLiteException.class)
    public ResponseEntity<Map<String, String>> sqlite(SQLiteException ex) throws SQLiteException {
        if (!SqliteTransactions.busy(ex)) throw ex;
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, "1")
                .body(Map.of("message", "本机训练库暂时繁忙，请稍后核对保存结果再重试"));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> status(ResponseStatusException ex) {
        return ResponseEntity.status(ex.getStatusCode()).body(Map.of("message", ex.getReason() == null ? "请求未完成" : ex.getReason()));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, IllegalArgumentException.class})
    public ResponseEntity<Map<String, String>> invalid(Exception ex) {
        return ResponseEntity.badRequest().body(Map.of("message", "输入格式有误，请检查后重试"));
    }
}
