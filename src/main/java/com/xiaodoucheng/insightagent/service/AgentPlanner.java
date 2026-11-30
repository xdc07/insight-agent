package com.xiaodoucheng.insightagent.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaodoucheng.insightagent.common.Result;
import com.xiaodoucheng.insightagent.dto.PlanDTO;
import com.xiaodoucheng.insightagent.dto.PlanStepDTO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 任务规划：把用户的问题拆成一份结构化执行计划。
 * 规划时先把数据集的列信息给模型，计划里引用的列名才不会是编的。
 * 生成之后逐项校验，校验不过就把错误发回模型改一次，还不过就报错，不执行非法计划。
 */
@Slf4j
@Service
public class AgentPlanner {

    private static final int MAX_STEPS = 6;
    private static final Set<String> TOOL_WHITELIST = Set.of(
            "getDatasetOverview", "groupStats", "trendAnalysis", "chartData");
    private static final Set<String> AGG_WHITELIST = Set.of("SUM", "AVG", "COUNT", "MAX", "MIN");
    private static final Set<String> CHART_WHITELIST = Set.of("bar", "line", "pie");

    private final ChatClient chatClient;
    private final DatasetService datasetService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public AgentPlanner(ChatClient.Builder chatClientBuilder, DatasetService datasetService) {
        this.chatClient = chatClientBuilder.build();
        this.datasetService = datasetService;
    }

    public Result generatePlan(Long datasetId, String question) {
        if (question == null || question.isBlank()) {
            return Result.fail("问题不能为空");
        }
        Result overviewResult = datasetService.overview(datasetId);
        if (!Boolean.TRUE.equals(overviewResult.getSuccess())) {
            return overviewResult;
        }
        Map<String, Object> overview = (Map<String, Object>) overviewResult.getData();
        List<Map<String, Object>> columns = (List<Map<String, Object>>) overview.get("columns");
        Map<String, String> columnTypes = new LinkedHashMap<>();
        StringBuilder columnText = new StringBuilder();
        for (Map<String, Object> col : columns) {
            String name = String.valueOf(col.get("name"));
            String type = String.valueOf(col.get("type"));
            columnTypes.put(name, type);
            columnText.append(name).append("（").append(type).append("）\n");
        }

        PlanDTO plan;
        try {
            plan = callPlanner(question, columnText.toString(), null);
        } catch (Exception e) {
            log.error("生成执行计划失败", e);
            return Result.fail("生成执行计划失败：" + e.getMessage());
        }

        List<String> errors = validate(plan, columnTypes);
        if (!errors.isEmpty()) {
            log.warn("计划校验未通过，尝试让模型修正：{}", errors);
            try {
                plan = callPlanner(question, columnText.toString(), String.join("；", errors));
            } catch (Exception e) {
                log.error("修正执行计划失败", e);
                return Result.fail("生成执行计划失败：" + e.getMessage());
            }
            errors = validate(plan, columnTypes);
            if (!errors.isEmpty()) {
                return Result.fail("计划校验未通过：" + String.join("；", errors));
            }
        }
        return Result.ok(plan);
    }

    private PlanDTO callPlanner(String question, String columnText, String fixHint) {
        String userText = "数据集的列如下（列名和类型）：\n" + columnText
                + "\n用户问题：" + question;
        if (fixHint != null) {
            userText += "\n\n上一版计划有这些问题，请修正后重新给出完整计划：" + fixHint;
        }
        try {
            return chatClient.prompt()
                    .system("""
                            你是数据分析任务规划助手。把用户的问题拆成执行计划，只输出结构化结果。
                            可用工具只有四个：
                            getDatasetOverview：获取数据集概况，无额外参数。
                            groupStats：分组统计，参数 groupColumn（分组列名）、valueColumn（数值列名）、agg（SUM/AVG/COUNT/MAX/MIN）。
                            trendAnalysis：趋势分析，参数 dateColumn（日期列名）、valueColumn（数值列名）、agg（SUM/AVG/COUNT/MAX/MIN）。
                            chartData：生成图表数据，参数 chartType（bar/line/pie）、categoryColumn（类目列名）、valueColumn（数值列名）、agg（SUM/AVG/COUNT/MAX/MIN）。
                            规则：步骤最多 6 步，stepNo 从 1 开始连续编号；列名只能用给出的列，不要编造；
                            valueColumn 必须是 numeric 类型的列；简单问题可以只拆 1 步，不要为了凑步数拆无意义的步骤。""")
                    .user(userText)
                    .call()
                    .entity(PlanDTO.class);
        } catch (Exception entityFail) {
            log.warn("结构化输出解析失败，改走纯文本 JSON 解析", entityFail);
            String content = chatClient.prompt()
                    .system("你是数据分析任务规划助手。只输出一个 JSON 对象，不要输出任何其他文字，不要用 markdown 代码块。"
                            + "JSON 格式：{\"goal\":\"任务目标\",\"steps\":[{\"stepNo\":1,\"description\":\"这一步干什么\",\"toolName\":\"工具名\",\"arguments\":{}}]}。"
                            + "可用工具：getDatasetOverview（无参数）、groupStats（groupColumn、valueColumn、agg）、"
                            + "trendAnalysis（dateColumn、valueColumn、agg）、chartData（chartType、categoryColumn、valueColumn、agg）。"
                            + "agg 只能是 SUM/AVG/COUNT/MAX/MIN，chartType 只能是 bar/line/pie。"
                            + "步骤最多 6 步，列名只能用给出的列，valueColumn 必须是 numeric 列。")
                    .user(userText)
                    .call()
                    .content();
            try {
                String json = content.trim()
                        .replaceFirst("^```json\\s*", "")
                        .replaceFirst("^```\\s*", "")
                        .replaceFirst("\\s*```$", "");
                return objectMapper.readValue(json, PlanDTO.class);
            } catch (Exception e) {
                throw new RuntimeException("计划 JSON 解析失败：" + e.getMessage(), e);
            }
        }
    }

    private List<String> validate(PlanDTO plan, Map<String, String> columnTypes) {
        List<String> errors = new ArrayList<>();
        if (plan == null) {
            errors.add("计划为空");
            return errors;
        }
        if (plan.getSteps() == null || plan.getSteps().isEmpty()) {
            errors.add("计划没有步骤");
            return errors;
        }
        if (plan.getSteps().size() > MAX_STEPS) {
            errors.add("步骤数超过上限 " + MAX_STEPS);
        }
        for (int i = 0; i < plan.getSteps().size(); i++) {
            PlanStepDTO step = plan.getSteps().get(i);
            String prefix = "第 " + (i + 1) + " 步：";
            if (step.getStepNo() == null || step.getStepNo() != i + 1) {
                errors.add(prefix + "stepNo 应该是 " + (i + 1));
            }
            if (step.getToolName() == null || !TOOL_WHITELIST.contains(step.getToolName())) {
                errors.add(prefix + "工具名不合法：" + step.getToolName());
                continue;
            }
            Map<String, Object> args = step.getArguments() == null ? Map.of() : step.getArguments();
            switch (step.getToolName()) {
                case "getDatasetOverview" -> {
                }
                case "groupStats" -> {
                    checkColumn(errors, prefix, args, "groupColumn", columnTypes, false);
                    checkColumn(errors, prefix, args, "valueColumn", columnTypes, true);
                    checkAgg(errors, prefix, args);
                }
                case "trendAnalysis" -> {
                    checkColumn(errors, prefix, args, "dateColumn", columnTypes, false);
                    checkColumn(errors, prefix, args, "valueColumn", columnTypes, true);
                    checkAgg(errors, prefix, args);
                }
                case "chartData" -> {
                    Object chartType = args.get("chartType");
                    if (chartType == null || !CHART_WHITELIST.contains(String.valueOf(chartType))) {
                        errors.add(prefix + "chartType 不合法：" + chartType);
                    }
                    checkColumn(errors, prefix, args, "categoryColumn", columnTypes, false);
                    checkColumn(errors, prefix, args, "valueColumn", columnTypes, true);
                    checkAgg(errors, prefix, args);
                }
                default -> errors.add(prefix + "工具名不合法：" + step.getToolName());
            }
        }
        return errors;
    }

    private void checkColumn(List<String> errors, String prefix, Map<String, Object> args,
                             String param, Map<String, String> columnTypes, boolean mustNumeric) {
        Object value = args.get(param);
        if (value == null || String.valueOf(value).isBlank()) {
            errors.add(prefix + "缺少参数 " + param);
            return;
        }
        String column = String.valueOf(value);
        if (!columnTypes.containsKey(column)) {
            errors.add(prefix + "列名不存在：" + column);
            return;
        }
        if (mustNumeric && !"numeric".equals(columnTypes.get(column))) {
            errors.add(prefix + "列 " + column + " 不是数值列，不能做数值统计");
        }
    }

    private void checkAgg(List<String> errors, String prefix, Map<String, Object> args) {
        Object agg = args.get("agg");
        if (agg == null || !AGG_WHITELIST.contains(String.valueOf(agg).toUpperCase())) {
            errors.add(prefix + "agg 不合法：" + agg);
        }
    }
}
