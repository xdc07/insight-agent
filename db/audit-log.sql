-- 管理员操作审计日志：谁在什么时候对什么做了什么操作
-- 在 Navicat 里连 3307 那个库执行

CREATE TABLE IF NOT EXISTS audit_log (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL COMMENT '操作人用户ID',
    action VARCHAR(64) NOT NULL COMMENT '操作类型，如 DELETE_DATASET、UPDATE_ROLE',
    target_type VARCHAR(64) NOT NULL COMMENT '操作对象类型，如 DATASET、USER',
    target_id BIGINT NULL COMMENT '操作对象ID',
    detail VARCHAR(512) NULL COMMENT '补充说明，如角色从 USER 改为 ADMIN',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    INDEX idx_audit_user_id (user_id),
    INDEX idx_audit_create_time (create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='管理员操作审计日志';
