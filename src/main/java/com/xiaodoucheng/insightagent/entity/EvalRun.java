package com.xiaodoucheng.insightagent.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 一次 Agent 评估运行的汇总：跑了几道题、过了几道、平均每题多久。 */
@Data
@TableName("eval_run")
public class EvalRun {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private Long datasetId;
    private String status;
    private Integer totalCases;
    private Integer passedCases;
    private Long avgLatencyMs;
    private LocalDateTime createTime;
    private LocalDateTime finishTime;
}
