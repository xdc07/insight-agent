package com.xiaodoucheng.insightagent.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 评估里一道题的结果：期望调什么工具、实际调了什么、过没过、用了多久。 */
@Data
@TableName("eval_case_result")
public class EvalCaseResult {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long runId;
    private Long taskId;
    private String caseName;
    private String question;
    private String expectedTools;
    private String actualTools;
    private Integer passed;
    private Long latencyMs;
    private String detail;
    private LocalDateTime createTime;
}
