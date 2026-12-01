-- Agent 自动评估：一次评估运行 + 每道题的结果
-- 在 Navicat 里连 3307 那个库执行

CREATE TABLE IF NOT EXISTS eval_run (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL COMMENT '发起评估的用户ID',
    dataset_id BIGINT NOT NULL COMMENT '评估用的数据集ID',
    status VARCHAR(32) NOT NULL COMMENT 'RUNNING / DONE',
    total_cases INT NOT NULL DEFAULT 0 COMMENT '题目总数',
    passed_cases INT NOT NULL DEFAULT 0 COMMENT '通过题目数',
    avg_latency_ms BIGINT NULL COMMENT '每题平均端到端耗时（毫秒）',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    finish_time DATETIME NULL,
    PRIMARY KEY (id),
    INDEX idx_eval_run_user_id (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Agent 评估运行记录';

CREATE TABLE IF NOT EXISTS eval_case_result (
    id BIGINT NOT NULL AUTO_INCREMENT,
    run_id BIGINT NOT NULL COMMENT '所属评估运行ID',
    task_id BIGINT NULL COMMENT '这道题实际执行的 Agent 任务ID，可回查每步轨迹',
    case_name VARCHAR(128) NOT NULL COMMENT '题目名',
    question VARCHAR(512) NOT NULL COMMENT '题目问题',
    expected_tools VARCHAR(256) NULL COMMENT '期望调用的工具，逗号隔开',
    actual_tools VARCHAR(256) NULL COMMENT '实际调用的工具，逗号隔开',
    passed TINYINT NOT NULL DEFAULT 0 COMMENT '是否通过：1 通过 0 未通过',
    latency_ms BIGINT NULL COMMENT '这道题端到端耗时（毫秒）',
    detail VARCHAR(1024) NULL COMMENT '判定说明或失败原因',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    INDEX idx_eval_case_run_id (run_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Agent 评估每题结果';
