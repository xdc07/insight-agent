package com.xiaodoucheng.insightagent.dto;

import lombok.Data;

import java.util.List;

@Data
public class PlanDTO {

    // 任务目标，一句话概括要回答什么
    private String goal;

    private List<PlanStepDTO> steps;
}
