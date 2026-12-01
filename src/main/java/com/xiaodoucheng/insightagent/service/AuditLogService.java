package com.xiaodoucheng.insightagent.service;

import com.xiaodoucheng.insightagent.dto.UserDTO;
import com.xiaodoucheng.insightagent.entity.AuditLog;
import com.xiaodoucheng.insightagent.mapper.AuditLogMapper;
import com.xiaodoucheng.insightagent.utils.UserHolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 审计日志记录服务。设计原则：审计是旁路，写日志失败只打 error 日志，
 * 绝不能把管理员正在做的业务操作一起拖失败。
 */
@Slf4j
@Service
public class AuditLogService {

    private final AuditLogMapper auditLogMapper;

    public AuditLogService(AuditLogMapper auditLogMapper) {
        this.auditLogMapper = auditLogMapper;
    }

    public void log(String action, String targetType, Long targetId, String detail) {
        try {
            UserDTO user = UserHolder.getUser();
            AuditLog record = new AuditLog();
            record.setUserId(user == null ? 0L : user.getId());
            record.setAction(action);
            record.setTargetType(targetType);
            record.setTargetId(targetId);
            record.setDetail(detail);
            auditLogMapper.insert(record);
        } catch (Exception e) {
            log.error("审计日志写入失败，action={}，targetType={}，targetId={}", action, targetType, targetId, e);
        }
    }
}
