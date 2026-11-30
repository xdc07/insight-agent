package com.xiaodoucheng.insightagent.dto;

import lombok.Data;

import java.util.Map;

@Data
public class PlanStepDTO {

    // 第几步，从 1 开始
    private Integer stepNo;

    // 这一步要干什么
    private String description;

    // 工具名，只能是 getDatasetOverview、groupStats、trendAnalysis、chartData 之一
    private String toolName;

    // 工具参数，不同工具参数不同，执行前由 Planner 按工具逐项校验
    private Map<String, Object> arguments;
}
