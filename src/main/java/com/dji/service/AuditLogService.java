package com.dji.service;

import com.dji.entity.AuditLog;
import com.dji.repository.AuditLogRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 通用审计日志服务。各 Controller 注入后调用 record() 即可。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuditLogService {

    private final AuditLogRepository auditLogRepository;

    /**
     * 记录一条审计日志。
     *
     * @param module   模块名（如"租赁订单"）
     * @param action   操作（如"新增"、"修改"）
     * @param target   目标（如"订单 DEMO"）
     * @param detail   详情（JSON 文本）
     */
    public void record(String module, String action, String target, String detail) {
        AuditLog entry = new AuditLog();
        entry.setModule(module);
        entry.setAction(action);
        entry.setTarget(target);
        entry.setDetail(detail);
        // operatorName 由 MetaObjectHandler 从当前登录用户填充
        auditLogRepository.insert(entry);
        log.info("[AUDIT] {} | {} | {} | {}", module, action, target, detail);
    }

    /** 无登录上下文的系统任务审计。 */
    public void recordSystem(String module, String action, String target, String detail) {
        AuditLog entry = new AuditLog();
        entry.setModule(module);
        entry.setAction(action);
        entry.setTarget(target);
        entry.setDetail(detail);
        entry.setOperatorName("系统定时任务");
        auditLogRepository.insert(entry);
        log.info("[AUDIT][SYSTEM] {} | {} | {} | {}", module, action, target, detail);
    }
}
