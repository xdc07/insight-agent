package com.xiaodoucheng.insightagent.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("agent_task_step")
public class AgentTaskStep {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long taskId;
    // 第几步，从 1 开始
    private Integer stepNo;
    // 这一步要干什么，模型生成计划时写的说明
    private String description;
    // 调用的工具名，只能是四个数据工具之一
    private String toolName;
    private String argumentsJson;
    // PENDING 待执行、RUNNING 执行中、SUCCESS 成功、FAILED 失败
    private String status;
    // 这一步查到的完整数据，JSON 存着
    private String resultJson;
    // 给汇总模型看的摘要，结果太大时只喂摘要，控制上下文长度
    private String resultSummary;
    private String errorMessage;
    private Integer retryCount;
    private LocalDateTime startTime;
    private LocalDateTime finishTime;
    private Long durationMs;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
