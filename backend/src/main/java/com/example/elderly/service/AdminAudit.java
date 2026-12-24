package com.example.elderly.service;

import com.example.elderly.util.LoginUserUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class AdminAudit {
    private final JdbcTemplate db;
    public void record(String module, String type, String content) {
        write(LoginUserUtil.getUserId(), module, type, content, "SUCCESS");
    }

    public void write(Long operator, String module, String type, String content, String status) {
        db.update("INSERT INTO operation_log(operate_time,operator,operate_type,module,content,status) VALUES(NOW(),?,?,?,?,?)",
                operator == null ? "系统" : "#" + operator, type, module, content, status);
    }
}
