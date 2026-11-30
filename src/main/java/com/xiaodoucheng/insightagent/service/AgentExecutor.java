package com.xiaodoucheng.insightagent.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaodoucheng.insightagent.common.Result;
import com.xiaodoucheng.insightagent.dto.PlanDTO;
import com.xiaodoucheng.insightagent.dto.PlanStepDTO;
import com.xiaodoucheng.insightagent.entity.AgentTaskStep;
import com.xiaodoucheng.insightagent.mapper.AgentTaskStepMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 步骤执行：按已校验的计划，一步步直接调用 DatasetService。
 * 不让模型在执行循环里重新决定工具，每一步是确定的、可记录的。
 * 单步失败只重试一次（仅限抛异常这类可重试错误），参数类错误不重试；
 * 一步失败不拖垮其他步骤，继续往下跑。
 */
@Slf4j
@Service
public class AgentExecutor {

    // 汇总时喂给模型的单步结果上限，完整结果照样存库
    private static final int SUMMARY_LIMIT = 2000;

    private final DatasetService datasetService;
    private final AgentTaskStepMapper stepMapper;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public AgentExecutor(DatasetService datasetService, AgentTaskStepMapper stepMapper) {
        this.datasetService = datasetService;
        this.stepMapper = stepMapper;
    }

    public List<AgentTaskStep> execute(Long taskId, Long datasetId, PlanDTO plan) {
        List<AgentTaskStep> finished = new ArrayList<>();
        for (PlanStepDTO planStep : plan.getSteps()) {
            AgentTaskStep step = new AgentTaskStep();
            step.setTaskId(taskId);
            step.setStepNo(planStep.getStepNo());
            step.setDescription(planStep.getDescription());
            step.setToolName(planStep.getToolName());
            step.setArgumentsJson(toJson(planStep.getArguments()));
            step.setStatus("PENDING");
            step.setRetryCount(0);
            stepMapper.insert(step);

            step.setStatus("RUNNING");
            step.setStartTime(LocalDateTime.now());
            stepMapper.updateById(step);

            long start = System.currentTimeMillis();
            Result result = null;
            Exception lastError = null;
            for (int attempt = 1; attempt <= 2; attempt++) {
                try {
                    result = callTool(datasetId, planStep);
                    lastError = null;
                    break;
                } catch (Exception e) {
                    lastError = e;
                    if (attempt == 1) {
                        step.setRetryCount(1);
                        log.warn("任务 {} 第 {} 步执行异常，重试一次", taskId, planStep.getStepNo(), e);
                    }
                }
            }
            step.setDurationMs(System.currentTimeMillis() - start);
            step.setFinishTime(LocalDateTime.now());

            if (lastError != null) {
                step.setStatus("FAILED");
                step.setErrorMessage("执行异常：" + lastError.getMessage());
            } else if (result == null || !Boolean.TRUE.equals(result.getSuccess())) {
                step.setStatus("FAILED");
                step.setErrorMessage(result == null ? "工具没有返回结果" : result.getErrorMsg());
            } else {
                step.setStatus("SUCCESS");
                String json = toJson(result.getData());
                step.setResultJson(json);
                step.setResultSummary(json.length() > SUMMARY_LIMIT
                        ? json.substring(0, SUMMARY_LIMIT) + "（结果过长已截断）" : json);
            }
            stepMapper.updateById(step);
            finished.add(step);
        }
        return finished;
    }

    private Result callTool(Long datasetId, PlanStepDTO step) {
        Map<String, Object> args = step.getArguments() == null ? Map.of() : step.getArguments();
        return switch (step.getToolName()) {
            case "getDatasetOverview" -> datasetService.overview(datasetId);
            case "groupStats" -> datasetService.groupBy(datasetId,
                    str(args, "groupColumn"), str(args, "valueColumn"), str(args, "agg"));
            case "trendAnalysis" -> datasetService.trend(datasetId,
                    str(args, "dateColumn"), str(args, "valueColumn"), str(args, "agg"));
            case "chartData" -> datasetService.chartData(datasetId,
                    str(args, "chartType"), str(args, "categoryColumn"), str(args, "valueColumn"), str(args, "agg"));
            default -> Result.fail("工具名不合法：" + step.getToolName());
        };
    }

    private String str(Map<String, Object> args, String key) {
        Object value = args.get(key);
        return value == null ? null : String.valueOf(value);
    }

    private String toJson(Object data) {
        try {
            return objectMapper.writeValueAsString(data);
        } catch (Exception e) {
            return String.valueOf(data);
        }
    }
}
