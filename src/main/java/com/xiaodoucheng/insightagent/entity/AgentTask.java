package com.xiaodoucheng.insightagent.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("agent_task")
public class AgentTask {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private Long datasetId;
    private String question;
    // 模型生成计划时给出的任务目标，一句话
    private String goal;
    // 模型生成的执行计划，JSON 存着，查任务详情的时候原样返回给前端展示
    private String planJson;
    // RUNNING 执行中、DONE 全部成功、PARTIAL_SUCCESS 部分成功、FAILED 失败
    private String status;
    private String finalAnswer;
    private String errorMessage;
    private LocalDateTime createTime;
    private LocalDateTime startTime;
    private LocalDateTime finishTime;
    private LocalDateTime updateTime;
}
