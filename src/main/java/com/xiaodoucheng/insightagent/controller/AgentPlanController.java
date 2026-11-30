package com.xiaodoucheng.insightagent.controller;

import com.xiaodoucheng.insightagent.common.Result;
import com.xiaodoucheng.insightagent.service.AgentPlanService;
import com.xiaodoucheng.insightagent.service.AgentPlanner;
import com.xiaodoucheng.insightagent.service.AgentTaskQueryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/agent/plan")
public class AgentPlanController {

    private final AgentPlanner agentPlanner;
    private final AgentPlanService agentPlanService;
    private final AgentTaskQueryService agentTaskQueryService;

    public AgentPlanController(AgentPlanner agentPlanner, AgentPlanService agentPlanService,
                               AgentTaskQueryService agentTaskQueryService) {
        this.agentPlanner = agentPlanner;
        this.agentPlanService = agentPlanService;
        this.agentTaskQueryService = agentTaskQueryService;
    }

    // 只生成和校验计划，不执行。单独验证 Planner 用。
    @PostMapping("/preview/{datasetId}")
    public Result preview(@PathVariable Long datasetId, @RequestParam String question) {
        return agentPlanner.generatePlan(datasetId, question);
    }

    // 创建任务，后台执行，立刻返回 taskId
    @PostMapping("/{datasetId}")
    public Result create(@PathVariable Long datasetId, @RequestParam String question) {
        return agentPlanService.createTask(datasetId, question);
    }

    // 按 taskId 查任务详情，包含计划、每步状态和最终回答
    @GetMapping("/{taskId}")
    public Result get(@PathVariable Long taskId) {
        return agentTaskQueryService.getTask(taskId);
    }
}
